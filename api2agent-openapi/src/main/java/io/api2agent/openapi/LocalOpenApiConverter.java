package io.api2agent.openapi;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.events.AliasEvent;
import org.yaml.snakeyaml.events.CollectionEndEvent;
import org.yaml.snakeyaml.events.CollectionStartEvent;
import org.yaml.snakeyaml.events.NodeEvent;
import org.yaml.snakeyaml.events.ScalarEvent;

public final class LocalOpenApiConverter {
    private static final int MAX_BYTES = 65536;
    private static final int MAX_DEPTH = 32;
    private static final StreamReadConstraints LIMITS = StreamReadConstraints.builder()
            .maxNestingDepth(MAX_DEPTH).maxStringLength(MAX_BYTES).maxNumberLength(128).build();
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(LIMITS).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private static final JsonMapper YAML = JsonMapper.builder(YAMLFactory.builder()
                    .enable(YAMLParser.Feature.PARSE_BOOLEAN_LIKE_WORDS_AS_STRINGS)
                    .streamReadConstraints(LIMITS).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    public ConversionResult convert(Path file) throws IOException {
        var model = new OperationNormalizer().normalize(read(file));
        byte[] canonical = JSON.writeValueAsBytes(model);
        return new ConversionResult(model, new String(canonical, StandardCharsets.UTF_8), sha256(canonical));
    }

    public CatalogReview inspect(Path file) throws IOException {
        return inspectDocument(read(file), CatalogNormalizer.Mode.STUDIO);
    }

    public CatalogReview inspectUpload(String filename, byte[] bytes) throws IOException {
        return inspectDocument(readDocument(filename, bytes), CatalogNormalizer.Mode.STUDIO);
    }

    public CatalogReview inspectStudioImport(String filename, byte[] bytes, String sourceOrigin) throws IOException {
        return inspectDocument(readDocument(filename, bytes), new CatalogNormalizer(CatalogNormalizer.Mode.STUDIO_IMPORT, sourceOrigin));
    }

    public CatalogReview inspectNativeJavaUpload(String filename, byte[] bytes) throws IOException {
        return inspectDocument(readDocument(filename, bytes), CatalogNormalizer.Mode.NATIVE_JAVA);
    }

    public CatalogReview inspectQuickExampleUpload(String filename, byte[] bytes) throws IOException {
        return inspectDocument(readDocument(filename, bytes), CatalogNormalizer.Mode.QUICK_EXAMPLES);
    }

    private static CatalogReview inspectDocument(JsonNode document, CatalogNormalizer.Mode mode) throws IOException {
        return inspectDocument(document, new CatalogNormalizer(mode));
    }

    private static CatalogReview inspectDocument(JsonNode document, CatalogNormalizer normalizer) throws IOException {
        OpenApiFields.object(document);
        if ("2.0".equals(document.path("swagger").textValue())) {
            throw InvalidOpenApiException.unsupportedVersion();
        }
        var resolved = new LocalReferences(document).resolve();
        var catalog = normalizer.normalize(resolved);
        var tags = new java.util.HashMap<String, java.util.List<String>>();
        catalog.operations().forEach(operation -> tags.put(operation.operationId(), resolved.at(operation.sourcePointer()).path("tags")
                .valueStream().filter(JsonNode::isTextual).map(JsonNode::textValue)
                .filter(value -> !value.isBlank() && value.length() <= 60 && value.codePoints().noneMatch(Character::isISOControl))
                .distinct().limit(12).toList()));
        return new CatalogReview(catalog, resolved.at("/info/title").textValue(), resolved.at("/info/version").textValue(), tags);
    }

    public CatalogArtifact export(CatalogReview review, Path configuration) throws IOException {
        return exportReviewed(review, read(configuration));
    }

    public CatalogArtifact exportReviewed(CatalogReview review, JsonNode configuration) throws IOException {
        var artifact = new CatalogExporter().export(review, configuration);
        byte[] canonical = JSON.writeValueAsBytes(OpenApiFields.canonical(artifact));
        return new CatalogArtifact(new String(canonical, StandardCharsets.UTF_8), sha256(canonical));
    }

    private static JsonNode read(Path file) throws IOException {
        return readDocument(file.getFileName().toString(), readSource(file));
    }

    public static byte[] readSource(Path file) throws IOException {
        file = checkedFile(file);
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new InvalidOpenApiException("Document exceeds the 64 KiB limit.");
            return bytes;
        }
    }

    private static JsonNode readDocument(String filename, byte[] bytes) throws IOException {
        String name = filename.toLowerCase(Locale.ROOT);
        boolean yaml = name.endsWith(".yaml") || name.endsWith(".yml");
        if (!yaml && !name.endsWith(".json")) {
            throw new InvalidOpenApiException("Expected a JSON or YAML file.");
        }
        try {
            if (bytes.length > MAX_BYTES) {
                throw new InvalidOpenApiException("Document exceeds the 64 KiB limit.");
            }
            String source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (yaml) {
                checkYamlEvents(source);
            }
            return (yaml ? YAML : JSON).readTree(source);
        } catch (CharacterCodingException | JsonProcessingException | YAMLException | NumberFormatException invalid) {
            throw new InvalidOpenApiException("Invalid or unsupported document encoding or syntax.");
        }
    }

    private static void checkYamlEvents(String source) throws InvalidOpenApiException {
        int depth = 0;
        for (var event : new Yaml().parse(new StringReader(source))) {
            if (event instanceof AliasEvent || event instanceof NodeEvent node && node.getAnchor() != null
                    || event instanceof ScalarEvent scalar && scalar.getTag() != null
                    || event instanceof CollectionStartEvent collection && collection.getTag() != null) {
                throw new InvalidOpenApiException("YAML anchors, aliases and explicit tags are unsupported.");
            }
            if (event instanceof CollectionStartEvent) {
                depth++;
                if (depth > MAX_DEPTH) {
                    throw new InvalidOpenApiException("Document exceeds the nesting limit.");
                }
            } else if (event instanceof CollectionEndEvent) {
                depth--;
            }
        }
    }

    private static Path checkedFile(Path file) throws IOException {
        Path absolute = file.toAbsolutePath();
        if (file.getFileSystem() != FileSystems.getDefault() || absolute.toString().startsWith("\\\\")) {
            throw new InvalidOpenApiException("Expected a local filesystem path.");
        }
        Path parent = absolute.getRoot();
        for (Path component : absolute) {
            var attributes = Files.readAttributes(parent, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (component.toString().equals("..") || !attributes.isDirectory()
                    || attributes.isSymbolicLink() || attributes.isOther()) {
                throw new InvalidOpenApiException("Expected a local directory without links or parent traversal.");
            }
            parent = parent.resolve(component);
        }
        if (!Files.isRegularFile(absolute, LinkOption.NOFOLLOW_LINKS)) {
            throw new InvalidOpenApiException("Expected a regular local file.");
        }
        return absolute;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

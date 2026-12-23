package io.api2agent.studio;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;

final class LocalTls {
    private LocalTls() {}

    static String configure(Path directory, Connector connector) throws Exception {
        var bin = Path.of(System.getProperty("java.home"), "bin");
        var keytool = bin.resolve(Files.exists(bin.resolve("keytool.exe")) ? "keytool.exe" : "keytool");
        var password = UUID.randomUUID().toString();
        var path = directory.resolve("local.p12");
        var command = new ProcessBuilder(keytool.toString(), "-genkeypair", "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=API2Agent Local", "-ext", "SAN=ip:127.0.0.1", "-validity", "1",
                "-alias", "local", "-storetype", "PKCS12", "-keystore", path.toString(),
                "-storepass:env", "API2AGENT_LOCAL_KEYSTORE_PASSWORD", "-noprompt");
        command.environment().put("API2AGENT_LOCAL_KEYSTORE_PASSWORD", password);
        var process = command.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Unable to generate the local TLS certificate.");
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(path)) {
            keys.load(input, password.toCharArray());
        } finally {
            Files.deleteIfExists(path);
        }
        var host = new SSLHostConfig();
        host.setProtocols("+TLSv1.3,+TLSv1.2");
        var certificate = new SSLHostConfigCertificate(host, SSLHostConfigCertificate.Type.RSA);
        certificate.setCertificateKeystore(keys);
        certificate.setCertificateKeystorePassword(password);
        certificate.setCertificateKeyAlias("local");
        host.addCertificate(certificate);
        connector.setScheme("https");
        connector.setSecure(true);
        connector.setProperty("SSLEnabled", "true");
        connector.addSslHostConfig(host);
        return Base64.getEncoder().encodeToString(keys.getCertificate("local").getEncoded());
    }

    static SSLContext trust(String certificate) throws IOException {
        try {
            var decoded = Base64.getDecoder().decode(certificate);
            var key = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(decoded));
            var store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setCertificateEntry("local", key);
            var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(store);
            var context = SSLContext.getInstance("TLS");
            context.init(null, managers.getTrustManagers(), null);
            return context;
        } catch (IllegalArgumentException | GeneralSecurityException invalid) {
            throw new IOException("Invalid local TLS certificate.");
        }
    }
}

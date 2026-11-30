package io.api2agent.openapi;

import io.api2agent.core.OperationCatalog;
import io.api2agent.core.OperationCatalog.Operation;
import java.util.List;
import java.util.Map;

public final class CatalogReview {
    private final OperationCatalog catalog;
    private final String title;
    private final String version;
    private final Map<String, List<String>> tags;

    CatalogReview(OperationCatalog catalog, String title, String version, Map<String, List<String>> tags) {
        this.catalog = catalog;
        this.title = title;
        this.version = version;
        this.tags = Map.copyOf(tags);
    }

    public String title() {
        return title;
    }

    public String version() {
        return version;
    }

    public List<String> tags(String operation) {
        return tags.getOrDefault(operation, List.of());
    }

    public OperationCatalog catalog() {
        return catalog;
    }

    public List<Operation> operations() {
        return catalog.operations();
    }
}

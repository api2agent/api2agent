package io.api2agent.openapi;

import io.api2agent.core.OperationCatalog;
import io.api2agent.core.OperationCatalog.Operation;
import java.util.List;

public final class CatalogReview {
    private final OperationCatalog catalog;

    CatalogReview(OperationCatalog catalog) {
        this.catalog = catalog;
    }

    public OperationCatalog catalog() {
        return catalog;
    }

    public List<Operation> operations() {
        return catalog.operations();
    }
}

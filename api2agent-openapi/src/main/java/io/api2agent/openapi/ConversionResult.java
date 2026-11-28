package io.api2agent.openapi;

import io.api2agent.core.OperationModel;

public record ConversionResult(OperationModel model, String canonicalJson, String sha256) {}

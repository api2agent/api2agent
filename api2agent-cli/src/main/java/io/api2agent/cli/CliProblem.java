package io.api2agent.cli;

final class CliProblem extends IllegalArgumentException {
    private final String code;

    CliProblem(String code, String message) {
        super(message);
        this.code = code;
    }

    String code() {
        return code;
    }
}

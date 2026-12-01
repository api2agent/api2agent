package io.api2agent.cli;

import io.api2agent.studio.StudioDeployment;

final class CliProblem extends IllegalArgumentException {
    private final String code;
    private final StudioDeployment.Problem deploymentProblem;

    CliProblem(String code, String message) {
        this(code, message, null);
    }

    CliProblem(StudioDeployment.Problem problem) {
        this(problem.name(), problem.guidance(), problem);
    }

    private CliProblem(String code, String message, StudioDeployment.Problem problem) {
        super(message);
        this.code = code;
        deploymentProblem = problem;
    }

    String code() {
        return code;
    }

    StudioDeployment.Problem deploymentProblem() {
        return deploymentProblem;
    }
}

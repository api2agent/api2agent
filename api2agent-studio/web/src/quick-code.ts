import { a2aLanguages, a2aLauncher, isA2aLanguage } from './quick-code-a2a'

export type QuickProtocol = 'A2A' | 'MCP'

export interface QuickConversion {
  title: string
  server?: string
  protocol: QuickProtocol
  mappings: { operation: string; method: string; path: string }[]
  excluded: { operation: string; reason: string }[]
  plan?: string
  javaSource?: string
  project?: string
}

export const primaryLanguages = {
  python: { label: 'Python', file: 'agent.py', run: 'python agent.py' },
  java: { label: 'Java', file: 'Agent.java', run: 'java Agent.java' },
  node: { label: 'Node.js', file: 'agent.mjs', run: 'node agent.mjs' },
} as const

export const languages = { ...primaryLanguages, ...a2aLanguages }
export type Language = keyof typeof languages

export function quickCode(conversion: QuickConversion, language: Language): string {
  if (!conversion.plan || !conversion.server || !conversion.mappings.length) return ''

  const chunks = conversion.plan.match(/.{1,76}/g) ?? []
  const lines = conversion.mappings.map(({ method, path, operation }) => JSON.stringify(`${method} ${path} → ${operation}`))
  const target = JSON.stringify(conversion.server)
  const protocol = JSON.stringify(conversion.protocol)

  if (isA2aLanguage(language)) {
    return conversion.protocol === 'A2A' ? a2aLauncher(language, { target, lines, chunks, plan: conversion.plan }) : ''
  }

  if (language === 'python') return `import base64
import os
import subprocess
import sys

DESTINATION = ${target}
PROTOCOL = ${protocol}
ROUTES = [
${lines.map(line => `    ${line},`).join('\n')}
]

def main(plan):
    if len(sys.argv) != 2:
        raise SystemExit("Pass the approved peer IPs as one comma-separated argument.")
    jar = os.environ.get("API2AGENT_JAR", "api2agent.jar")
    print(f"{PROTOCOL} → {DESTINATION}", file=sys.stderr)
    print("\\n".join(ROUTES), file=sys.stderr)
    return subprocess.run(
        ["java", "-jar", jar, "quick", "--peers", sys.argv[1]],
        input=base64.b64decode(plan),
    ).returncode

if __name__ == "__main__":
    raise SystemExit(main(
${chunks.map(chunk => `        "${chunk}"`).join('\n')}
    ))
`

  if (language === 'java') return `import java.io.IOException;
import java.util.Base64;
import java.util.List;

public class Agent {
    private static final String DESTINATION = ${target};
    private static final String PROTOCOL = ${protocol};
    private static final List<String> ROUTES = List.of(
${lines.map(line => `            ${line}`).join(',\n')}
    );

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Pass the approved peer IPs as one comma-separated argument.");
        }
        String jar = System.getenv().getOrDefault("API2AGENT_JAR", "api2agent.jar");
        System.err.println(PROTOCOL + " → " + DESTINATION);
        ROUTES.forEach(System.err::println);
        var runtime = new ProcessBuilder("java", "-jar", jar, "quick", "--peers", args[0])
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        try (var input = runtime.getOutputStream()) {
            input.write(Base64.getDecoder().decode(plan()));
        }
        System.exit(runtime.waitFor());
    }

    private static String plan() {
        return String.join("", List.of(
${chunks.map(chunk => `                "${chunk}"`).join(',\n')}
        ));
    }
}
`

  return `import { spawnSync } from 'node:child_process'

const destination = ${target}
const protocol = ${protocol}
const routes = [
${lines.map(line => `  ${line},`).join('\n')}
]

function run(plan) {
  const peers = process.argv[2]
  if (!peers || process.argv.length !== 3) {
    throw new Error('Pass the approved peer IPs as one comma-separated argument.')
  }
  const jar = process.env.API2AGENT_JAR ?? 'api2agent.jar'
  console.error(protocol + ' → ' + destination)
  routes.forEach(route => console.error(route))
  const agent = spawnSync('java', ['-jar', jar, 'quick', '--peers', peers], {
    input: Buffer.from(plan, 'base64'),
    stdio: ['pipe', 'inherit', 'inherit'],
  })
  if (agent.error) throw agent.error
  process.exitCode = agent.status ?? 1
}

run([
${chunks.map(chunk => `  "${chunk}",`).join('\n')}
].join(''))
`
}

export const a2aLanguages = {
  go: { label: 'Go', file: 'agent.go', run: 'go run agent.go' },
  dotnet: { label: 'C# / .NET', file: 'Agent.cs', run: 'dotnet run --file Agent.cs --', requirement: 'Use .NET SDK 10 or later.' },
  rust: { label: 'Rust', file: 'agent.rs', build: 'rustc agent.rs', run: './agent', requirement: 'Run .\\agent.exe on Windows.' },
} as const

export type A2aLanguage = keyof typeof a2aLanguages

export function isA2aLanguage(value: string): value is A2aLanguage {
  return Object.hasOwn(a2aLanguages, value)
}

interface LauncherPlan {
  target: string
  lines: string[]
  chunks: string[]
  plan: string
}

function rustPlan(encoded: string): string {
  const raw = atob(encoded)
  const chunks = raw.match(/[\s\S]{1,72}/g) ?? []
  return chunks.map(chunk => {
    const literal = [...chunk].map(character => {
      const byte = character.charCodeAt(0)
      return byte < 32 || byte > 126 || byte === 34 || byte === 92
        ? '\\x' + byte.toString(16).padStart(2, '0') : character
    }).join('')
    return `        b"${literal}".as_slice(),`
  }).join('\n')
}

export function a2aLauncher(language: A2aLanguage, { target, lines, chunks, plan }: LauncherPlan): string {
  if (language === 'go') return `package main

import (
    "bytes"
    "encoding/base64"
    "fmt"
    "os"
    "os/exec"
    "strings"
)

const destination = ${target}
const protocol = "A2A"

func main() {
    if len(os.Args) != 2 {
        fmt.Fprintln(os.Stderr, "Pass the approved peer IPs as one comma-separated argument.")
        os.Exit(2)
    }

    jar := os.Getenv("API2AGENT_JAR")
    if jar == "" {
        jar = "api2agent.jar"
    }
    routes := []string{
${lines.map(line => `        ${line},`).join('\n')}
    }
    fmt.Fprintln(os.Stderr, protocol + " → " + destination)
    for _, route := range routes {
        fmt.Fprintln(os.Stderr, route)
    }

    review, err := base64.StdEncoding.DecodeString(strings.Join([]string{
${chunks.map(chunk => `        "${chunk}",`).join('\n')}
    }, ""))
    if err != nil {
        fmt.Fprintln(os.Stderr, err)
        os.Exit(1)
    }
    runtime := exec.Command("java", "-jar", jar, "quick", "--peers", os.Args[1])
    runtime.Stdin = bytes.NewReader(review)
    runtime.Stdout, runtime.Stderr = os.Stdout, os.Stderr
    if err := runtime.Run(); err != nil {
        if exit, ok := err.(*exec.ExitError); ok {
            os.Exit(exit.ExitCode())
        }
        fmt.Fprintln(os.Stderr, err)
        os.Exit(1)
    }
}
`

  if (language === 'dotnet') return `using System;
using System.Diagnostics;

const string destination = ${target};
const string protocol = "A2A";

if (args.Length != 1)
{
    Console.Error.WriteLine("Pass the approved peer IPs as one comma-separated argument.");
    return 2;
}

var jar = Environment.GetEnvironmentVariable("API2AGENT_JAR") ?? "api2agent.jar";
var routes = new[]
{
${lines.map(line => `    ${line},`).join('\n')}
};
Console.Error.WriteLine($"{protocol} → {destination}");
foreach (var route in routes)
{
    Console.Error.WriteLine(route);
}

var start = new ProcessStartInfo("java")
{
    UseShellExecute = false,
    RedirectStandardInput = true
};
foreach (var argument in new[] { "-jar", jar, "quick", "--peers", args[0] })
{
    start.ArgumentList.Add(argument);
}

var review = Convert.FromBase64String(string.Concat(
${chunks.map(chunk => `    "${chunk}"`).join(',\n')}
));
using var runtime = Process.Start(start) ?? throw new InvalidOperationException("Could not start API2Agent.");
runtime.StandardInput.BaseStream.Write(review);
runtime.StandardInput.Close();
runtime.WaitForExit();
return runtime.ExitCode;
`

  return `use std::env;
use std::io::{self, Write};
use std::process::{self, Command, Stdio};

const DESTINATION: &str = ${target};
const PROTOCOL: &str = "A2A";
const ROUTES: &[&str] = &[
${lines.map(line => `    ${line},`).join('\n')}
];

fn main() -> io::Result<()> {
    let args: Vec<_> = env::args_os().collect();
    if args.len() != 2 {
        eprintln!("Pass the approved peer IPs as one comma-separated argument.");
        process::exit(2);
    }

    let jar = env::var_os("API2AGENT_JAR").unwrap_or_else(|| "api2agent.jar".into());
    eprintln!("{PROTOCOL} → {DESTINATION}");
    for route in ROUTES {
        eprintln!("{route}");
    }

    let mut runtime = Command::new("java")
        .arg("-jar").arg(jar)
        .args(["quick", "--peers"]).arg(&args[1])
        .stdin(Stdio::piped())
        .spawn()?;
    let mut input = runtime.stdin.take().ok_or_else(|| io::Error::other("Could not open API2Agent input."))?;
    let written = input.write_all(&review());
    drop(input);
    let status = runtime.wait()?;
    written?;
    process::exit(status.code().unwrap_or(1));
}

fn review() -> Vec<u8> {
    [
${rustPlan(plan)}
    ].concat()
}
`
}

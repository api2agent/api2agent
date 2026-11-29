# Keycloak audience verification fixture

The optional check uses a disposable Keycloak 26.7.3 realm on a loopback-only port. It obtains a synthetic client-credentials access token, supplies the fixture public signing key to the runtime, and checks that validation succeeds for the configured audience and fails for a different audience. The standard reactor runs isolated JWT and REST tests without a container.

Run from the repository root in PowerShell with Java 25 and Podman. The realm import resolves the generated client credential from an environment variable. [Keycloak realm import](https://www.keycloak.org/server/importExport#_using_environment_variables_within_the_realm_configuration_files)

```powershell
$image = 'quay.io/keycloak/keycloak@sha256:e03b95891c214fba3ab72f12f40c983211549e817c5fce8d0f37761db04ae185'
$fixture = (Resolve-Path 'api2agent-security/src/test/resources/keycloak/import').Path
$name = 'api2agent-keycloak-' + [guid]::NewGuid().ToString('n')
$env:API2AGENT_KEYCLOAK_FIXTURE_SECRET = [guid]::NewGuid().ToString('n') + [guid]::NewGuid().ToString('n')
try {
    podman create --name $name --rm -p 127.0.0.1::8080 `
        -e API2AGENT_KEYCLOAK_FIXTURE_SECRET -e 'JAVA_OPTS_KC_HEAP=-Xms128m -Xmx384m' `
        $image start-dev --import-realm | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Failed to create the fixture.' }
    podman cp $fixture "${name}:/opt/keycloak/data/"
    if ($LASTEXITCODE -ne 0) { throw 'Failed to copy the fixture realm.' }
    podman start $name | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Failed to start the fixture.' }
    $address = (podman port $name 8080/tcp).Trim()
    if ($address -notmatch '^127\.0\.0\.1:\d+$') { throw 'Expected a loopback port.' }
    $issuer = "http://$address/realms/api2agent-fixture"
    $deadline = [DateTime]::UtcNow.AddMinutes(2)
    $ready = $false
    do {
        try {
            $metadata = Invoke-RestMethod "$issuer/.well-known/openid-configuration" -NoProxy -TimeoutSec 2
            $ready = $metadata.issuer -eq $issuer
        } catch {
            Start-Sleep -Milliseconds 500
        }
    } until ($ready -or [DateTime]::UtcNow -ge $deadline)
    if (-not $ready) { throw 'The fixture issuer did not become ready.' }
    .\mvnw.cmd -B -ntp -pl api2agent-security -am test '-Dtest=KeycloakFixtureCheck' `
        '-Dsurefire.failIfNoSpecifiedTests=false' "-Dapi2agent.keycloak.fixture=$issuer"
    if ($LASTEXITCODE -ne 0) { throw 'The Keycloak check failed.' }
} finally {
    podman rm --force --ignore $name | Out-Null
    $env:API2AGENT_KEYCLOAK_FIXTURE_SECRET = $null
}
```

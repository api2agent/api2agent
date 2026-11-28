# Security policy

## Status

Pre-release planning. There are no supported released versions yet. This file is a draft policy; the maintainer must configure a private vulnerability reporting channel before publication.

Report suspected vulnerabilities privately through the maintainer-approved channel (GitHub private vulnerability reporting if enabled). Do not disclose tokens, customer data, exploit details or sensitive infrastructure in public issues. The maintainer will define response and disclosure timelines before public release; no SLA is asserted here.

See `docs/SECURITY_ARCHITECTURE.md` and `docs/THREAT_MODEL.md` for mandatory controls and release gates. Production users must configure their own identity, least-privilege upstream credentials, allowed destinations, TLS, infrastructure secret storage and API-level authorization. The runtime does not certify upstream security or replace original authorization.

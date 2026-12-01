# Run a reviewed agent locally

The local agent starts the shared Java runtime from approved Live reads with explicitly anonymous upstream access. It preserves the reviewed HTTPS destination, numeric peers, concrete resource path, arguments and response projection. It uses a loopback HTTPS listener, an isolated certificate and temporary caller credentials. Startup and discovery do not invoke the upstream. Studio offers an explicit first call with the reviewed path and closes its agent when the review changes or the session ends.

The CLI distribution downloads a portable ZIP with its existing executable JAR, reviewed settings, Windows and POSIX launch scripts, and usage instructions. The archive excludes session credentials and TLS keys. Starting it creates a fresh local listener and connection file outside the archive. A separate CLI process can discover the Agent Card and invoke a reviewed A2A operation using that connection file.

The Studio Agent Card view shows the active listener's advertised address and authenticated operation catalog. After invocation it also shows the selected operation's latest projected A2A response in the current mode.

Verify the listener with an independent HTTPS client, including missing credentials and an unreviewed operation. Verify a separate process can start the downloaded package and make an authenticated A2A call. Production deployment continues through SPEC-008.

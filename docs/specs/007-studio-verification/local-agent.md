# Run a reviewed agent locally

The local agent starts the shared Java runtime from approved Live reads with explicitly anonymous upstream access. It preserves the reviewed HTTPS destination, numeric peers, concrete resource path, arguments and response projection. It uses a loopback HTTPS listener, an isolated certificate and temporary caller credentials. Startup and discovery do not invoke the upstream. Studio offers an explicit first call with the reviewed path and closes its agent when the review changes or the session ends.

On Windows x64, a CLI distribution provisioned with the Windows runtime template downloads a standalone executable. It contains a linked Java runtime, the executable JAR and approved settings. Double-clicking it opens the test window. The executable starts the runtime from a private temporary directory and removes that directory when the window closes. The locally generated executable is unsigned.

The portable ZIP contains the executable JAR, reviewed settings, launch scripts and usage instructions. The scripts open the same test window on a desktop with Java 25. macOS and Linux native distributions are pending platform verification. Both package formats exclude session credentials and TLS keys.

The test window lists reviewed resources and enabled protocols and sends the exact reviewed request only after the user selects **Run test**. It shows the upstream status and projected response. The command-line launch remains available and creates a fresh local listener and temporary connection file. A separate CLI process can discover the Agent Card and invoke a reviewed A2A operation using that file.

The Studio Agent Card view shows the active listener's advertised address and authenticated operation catalog. After invocation it also shows the selected operation's latest projected A2A response in the current mode.

Verify the listener with an independent HTTPS client, including missing credentials and an unreviewed operation. Verify a separate process can start the downloaded package and make an authenticated A2A call. Production deployment continues through SPEC-008.

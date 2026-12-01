# Docker

This is an illustrative pattern, not a tested integration. Generate the
runtime and application artifact before building the image. Use a Linux JDK of
the same architecture and C library/ABI as the base image; for example, do
not copy a glibc runtime into a musl-based Alpine image. Native application
dependencies, certificates, and other OS resources must also be compatible.
Run integration tests in the final image.

For an executable, self-contained JAR named `target/app.jar`, a project-root
build context, and a compatible base image:

```dockerfile
FROM your-compatible-linux-base-image
COPY target/slim-jre/ /opt/slim-jre/
COPY target/app.jar /app/app.jar
ENTRYPOINT ["/opt/slim-jre/bin/java", "-jar", "/app/app.jar"]
```

Replace the base image and JAR name; `-jar` is appropriate only if the artifact
is executable and includes or can access its dependencies. Check permissions
and executable files in the resulting image. This example does not install
system libraries or configure trust stores.

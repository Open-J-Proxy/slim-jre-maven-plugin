# Spring Boot applications

Package the application as an executable JAR before analyzing it. A Spring
Boot executable archive has its own layout, including application classes and
nested dependency JARs, and is not equivalent to a simple JAR with a normal
classpath. The plugin extracts `BOOT-INF/classes` and `BOOT-INF/lib` JARs for
analysis. Check the analysis report and test the generated runtime with the
actual packaged application.

Spring applications commonly use reflection, auto-configuration, service
providers, drivers, and features enabled only in particular profiles. Static
analysis can miss their module requirements. Add required JDK modules
explicitly and exercise the profiles and features used in production. A
successful build or Java launcher check is not a Spring Boot integration test.
The optional `validateApplication` check invokes `java -jar` and expects it to
exit before the timeout, so it is generally unsuitable for a server that
continues running. Use application-specific integration tests instead.

See [how it works](how-it-works.md) and
[troubleshooting](troubleshooting.md).

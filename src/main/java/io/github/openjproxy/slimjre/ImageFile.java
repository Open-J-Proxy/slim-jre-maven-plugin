package io.github.openjproxy.slimjre;

import java.io.File;
import org.apache.maven.plugins.annotations.Parameter;

/** A file or directory copied into an image. */
public class ImageFile {
    @Parameter(required = true)
    private File source;

    @Parameter(required = true)
    private String destination;

    @Parameter
    private String filePermissions = "644";

    @Parameter
    private String directoryPermissions = "755";

    @Parameter
    private String ownership;

    public File getSource() { return source; }
    public void setSource(File source) { this.source = source; }
    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }
    public String getFilePermissions() { return filePermissions; }
    public void setFilePermissions(String filePermissions) { this.filePermissions = filePermissions; }
    public String getDirectoryPermissions() { return directoryPermissions; }
    public void setDirectoryPermissions(String directoryPermissions) { this.directoryPermissions = directoryPermissions; }
    public String getOwnership() { return ownership; }
    public void setOwnership(String ownership) { this.ownership = ownership; }
}

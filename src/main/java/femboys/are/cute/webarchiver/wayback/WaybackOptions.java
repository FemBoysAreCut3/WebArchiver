package femboys.are.cute.webarchiver.wayback;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class WaybackOptions {

    public String url;
    public Path root = Path.of("archive");
    public boolean allTimestamps;
    public String from;
    public String to;
    public String snapshotAt;
    public boolean exactUrl;
    public boolean rewritten;
    public boolean subdomains;
    public boolean recursiveSubdomains;
    public int subdomainDepth = 1;
    public boolean pageRequisites;
    public boolean all;
    public boolean keepDuplicates;
    public boolean listOnly;
    public boolean resume;
    public boolean reset;
    public boolean keepState;
    public boolean mirror = true;
    public boolean warc = true;
    public boolean stripScripts;
    public int concurrency = 1;
    public int retry = 3;
    public double delaySeconds = 0;
    public int maxPages = 100;
    public final List<String> only = new ArrayList<>();
    public final List<String> exclude = new ArrayList<>();
}

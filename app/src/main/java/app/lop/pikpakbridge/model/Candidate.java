package app.lop.pikpakbridge.model;

public class Candidate {
    public final String magnet;
    public final String infoHash;
    public final String title;
    public final String innerPath;
    public final long sizeBytes;
    public final boolean exactSize;
    public final boolean totalSizeMatch;
    public final int nameScore;
    public final long seeders;
    public final String source;
    public final String matchLabel;
    public final String targetName;
    public final int score;

    public Candidate(String magnet, String infoHash, String title, String innerPath, long sizeBytes,
                     boolean exactSize, boolean totalSizeMatch, int nameScore, long seeders,
                     String source, String matchLabel, String targetName) {
        this.magnet = magnet;
        this.infoHash = infoHash == null ? "" : infoHash;
        this.title = title == null ? "" : title;
        this.innerPath = innerPath == null ? "" : innerPath;
        this.sizeBytes = sizeBytes;
        this.exactSize = exactSize;
        this.totalSizeMatch = totalSizeMatch;
        this.nameScore = nameScore;
        this.seeders = seeders;
        this.source = source == null ? "" : source;
        this.matchLabel = matchLabel == null ? "" : matchLabel;
        this.targetName = targetName == null ? "" : targetName;
        long seedBonus = Math.min(Math.max(seeders, 0), 1000);
        this.score = (exactSize ? 100000 : (totalSizeMatch ? 50000 : 0)) + nameScore * 50 + (int) Math.min(seedBonus, 499) + (exactSize ? 1000 : 0);
    }
}

package app.lop.pikpakbridge.model;

public class PFile {
    public final String id;
    public final String name;
    public final long size;
    public final String kind;
    public final String ext;
    public final String hash;
    public final String parentId;

    public PFile(String id, String name, long size, String kind, String ext, String hash, String parentId) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.size = size;
        this.kind = kind == null ? "" : kind;
        this.ext = ext == null ? "" : ext.toLowerCase();
        this.hash = hash == null ? "" : hash;
        this.parentId = parentId == null ? "" : parentId;
    }

    public boolean isFolder() {
        return "drive#folder".equals(kind);
    }

    public boolean isVideo() {
        String e = ext.startsWith(".") ? ext.substring(1) : ext;
        return e.matches("(?i)mp4|mkv|avi|mov|flv|wmv|ts|m2ts|webm|m4v|rmvb|mpg|mpeg");
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb);
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }
}

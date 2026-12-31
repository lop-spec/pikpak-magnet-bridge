package app.lop.pikpakbridge.core;

import android.os.Handler;
import android.os.Looper;

import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.model.PFile;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class UiEvents {
    private static final UiEvents INSTANCE = new UiEvents();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final StringBuilder recentLogs = new StringBuilder();
    private static final int MAX_LOG_CHARS = 60000;

    private UiEvents() {}

    public static UiEvents get() { return INSTANCE; }

    public interface Listener {
        void onLog(String line);
        void onShareParsed(String originLabel, PikPakParser.ShareResult result);
        void onFileMatch(FileMatch match);
        void onDirectMagnets(List<Candidate> candidates);
    }

    public static class FileMatch {
        public final PFile file;
        public final List<Candidate> candidates;
        public final String logsText;
        public final String sourceLabel;
        public FileMatch(PFile file, List<Candidate> candidates, String logsText, String sourceLabel) {
            this.file = file;
            this.candidates = candidates;
            this.logsText = logsText;
            this.sourceLabel = sourceLabel;
        }
    }

    public void addListener(Listener l) { if (l != null) listeners.addIfAbsent(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    public String recentLogsText() {
        synchronized (recentLogs) { return recentLogs.toString(); }
    }

    public void log(String line) {
        if (line == null) return;
        try {
            android.util.Log.i("PikPakBridge", line.length() > 3500 ? line.substring(0, 3500) : line);
        } catch (Throwable ignored) {}
        synchronized (recentLogs) {
            recentLogs.append(line).append('\n');
            if (recentLogs.length() > MAX_LOG_CHARS) {
                recentLogs.delete(0, recentLogs.length() - MAX_LOG_CHARS + 10000);
            }
        }
        main.post(() -> { for (Listener l : listeners) try { l.onLog(line); } catch (Exception ignored) {} });
    }

    public void shareParsed(String originLabel, PikPakParser.ShareResult r) {
        main.post(() -> { for (Listener l : listeners) try { l.onShareParsed(originLabel, r); } catch (Exception ignored) {} });
    }

    public void fileMatch(FileMatch m) {
        main.post(() -> { for (Listener l : listeners) try { l.onFileMatch(m); } catch (Exception ignored) {} });
    }

    public void directMagnets(List<Candidate> c) {
        main.post(() -> { for (Listener l : listeners) try { l.onDirectMagnets(c); } catch (Exception ignored) {} });
    }
}

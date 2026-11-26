package pt.up.fe.specs.clava.weaver;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

import pt.up.fe.specs.clava.ClavaLog;
import pt.up.fe.specs.util.SpecsLogs;
import pt.up.fe.specs.util.logging.TagLogger;

/**
 * Applies {@code DISABLE_CLAVA_INFO} for the duration of a session.
 * <p>
 * The Specs and Clava loggers are process-wide and cannot be scoped to a session, so concurrent sessions in one JVM
 * must agree on the setting. The first session applies it; the last one to close restores the levels it found.
 */
final class InfoLoggingPolicy implements AutoCloseable {

    private static Boolean disableInfo;
    private static int sessions;
    private static List<Runnable> restoreLevels = List.of();

    private boolean closed;

    private InfoLoggingPolicy() {
    }

    static synchronized InfoLoggingPolicy acquire(boolean requestedDisableInfo) {
        if (sessions > 0 && disableInfo != requestedDisableInfo) {
            throw new IllegalStateException("Active Clava sessions must use the same DISABLE_CLAVA_INFO policy");
        }

        if (sessions == 0) {
            disableInfo = requestedDisableInfo;
            if (requestedDisableInfo) {
                restoreLevels = List.of(silence(SpecsLogs.getSpecsLogger()), silence(ClavaLog.getLogger()));
            }
        }

        sessions++;
        return new InfoLoggingPolicy();
    }

    /** Raises every logger of {@code logger} to WARNING and returns how to undo it. */
    private static <T> Runnable silence(TagLogger<T> logger) {
        var tags = new ArrayList<T>(logger.getTags());
        tags.add(null); // root logger
        var levels = tags.stream().map(tag -> logger.getLogger(tag).getLevel()).toList();

        logger.setLevelAll(Level.WARNING);

        return () -> {
            for (int i = 0; i < tags.size(); i++) {
                logger.setLevel(tags.get(i), levels.get(i));
            }
        };
    }

    @Override
    public void close() {
        synchronized (InfoLoggingPolicy.class) {
            if (closed) {
                return;
            }
            closed = true;

            if (--sessions == 0) {
                restoreLevels.forEach(Runnable::run);
                restoreLevels = List.of();
                disableInfo = null;
            }
        }
    }
}

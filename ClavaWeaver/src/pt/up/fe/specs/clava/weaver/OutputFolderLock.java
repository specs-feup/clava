package pt.up.fe.specs.clava.weaver;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;

import pt.up.fe.specs.util.SpecsIo;
import pt.up.fe.specs.util.SpecsLogs;

/**
 * Exclusive ownership of an output folder, held while a weaver may write generated code into it.
 * <p>
 * Backed by an OS file lock on a sibling file, so it also excludes other processes. The lock file is left in place
 * so every process keeps locking the same inode.
 */
final class OutputFolderLock implements AutoCloseable {

    // Folders locked by this JVM. Checked before opening the lock file, because on some systems closing any channel
    // to a file releases every lock the process holds on it, including another session's.
    private static final Set<String> HELD = new HashSet<>();

    private final String folder;
    private final FileChannel channel;
    private boolean closed;

    private OutputFolderLock(String folder, FileChannel channel) {
        this.folder = folder;
        this.channel = channel;
    }

    /** @throws IllegalStateException if another session holds the folder */
    static OutputFolderLock acquire(File outputFolder) {
        String folder = SpecsIo.getCanonicalPath(outputFolder);
        Path destination = Path.of(folder);
        // Outside the generated tree, so code generation cannot replace it
        Path lockPath = destination.resolveSibling("." + destination.getFileName() + ".clava.lock");

        synchronized (HELD) {
            if (!HELD.add(folder)) {
                throw inUse(folder);
            }
        }

        try {
            return lock(folder, lockPath);
        } catch (RuntimeException | Error failure) {
            release(folder);
            throw failure;
        }
    }

    private static OutputFolderLock lock(String folder, Path lockPath) {
        FileChannel channel;
        try {
            Files.createDirectories(lockPath.getParent());
            channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new IllegalStateException("Could not lock output folder '" + folder + "'", e);
        }

        try {
            if (channel.tryLock() != null) {
                return new OutputFolderLock(folder, channel);
            }
        } catch (IOException e) {
            closeQuietly(channel, folder);
            throw new IllegalStateException("Could not lock output folder '" + folder + "'", e);
        }

        closeQuietly(channel, folder);
        throw inUse(folder);
    }

    private static void release(String folder) {
        synchronized (HELD) {
            HELD.remove(folder);
        }
    }

    private static IllegalStateException inUse(String folder) {
        return new IllegalStateException("Output folder '" + folder + "' is already owned by another active CxxWeaver");
    }

    boolean covers(File outputFolder) {
        return folder.equals(SpecsIo.getCanonicalPath(outputFolder));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            closeQuietly(channel, folder);
        } finally {
            release(folder);
        }
    }

    private static void closeQuietly(FileChannel channel, String folder) {
        try {
            // Closing the channel releases its lock
            channel.close();
        } catch (IOException e) {
            SpecsLogs.warn("Could not release output folder '" + folder + "'", e);
        }
    }
}

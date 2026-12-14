package stirling.software.officeconvert.cli;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

final class Guard {

    private final List<Path> inputs;
    private final Set<String> inputKeys = new HashSet<>();
    private final List<Path> produced = new ArrayList<>();
    private final Set<String> producedKeys = new HashSet<>();
    private final boolean overwrite;

    Guard(List<Path> inputs, boolean overwrite) {
        this.inputs = List.copyOf(inputs);
        this.overwrite = overwrite;
        for (Path in : inputs) {
            inputKeys.add(Targets.key(in));
        }
    }

    String refusal(Path input, Path target) {
        if (producedKeys.contains(Targets.key(input)) || same(input, produced)) {
            return "it was written by this run; it is not converted again";
        }
        if (inputKeys.contains(Targets.key(target)) || same(target, inputs)) {
            return target + " is an input of this run and is never overwritten";
        }
        return existingOutput(target);
    }

    // The refusal for an output that appeared after the check in refusal(): a concurrent process may have
    // finished while this one waited, and its file must be left alone unless --overwrite was given
    String existingOutput(Path target) {
        if (!overwrite && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return target + " already exists; give --overwrite to replace it";
        }
        return null;
    }

    // Claims an output for the length of one conversion, so two office-convert processes given the same
    // output cannot both pass the exists check above and then replace each other's finished file. The lock
    // is taken on a file named for the output in a per-user folder under the temp folder, never on the
    // output itself, so converters keep publishing by atomic move. Without --overwrite a held claim
    // refuses this run at once (null); with it the claim waits its turn. A killed process leaves its lock
    // to the operating system to release; a cleanly closed claim deletes its lock file.
    Claim claim(Path target) throws IOException {
        Path lock = lockFile(target);
        while (true) {
            FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                Object openedKey = fileKey(lock);
                FileLock handle = acquire(channel);
                if (handle == null) {
                    channel.close();
                    return null;
                }
                Object currentKey = fileKey(lock);
                if (openedKey == null || openedKey.equals(currentKey)) {
                    return new Claim(channel, handle, lock);
                }
                // The previous holder deleted its lock file while we waited, and a new file now
                // has this name: our channel holds a lock on the unlinked inode, not on the file
                // other processes will open. Release it and retry on the current file.
                try {
                    handle.release();
                } catch (IOException ignored) {
                    // closing the channel below releases the lock anyway
                }
                channel.close();
            } catch (IOException | RuntimeException e) {
                try {
                    channel.close();
                } catch (IOException ignored) {
                    // the failure being reported already explains the refusal
                }
                throw e;
            }
        }
    }

    private static Object fileKey(Path file) {
        try {
            return Files.readAttributes(file, BasicFileAttributes.class).fileKey();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private FileLock acquire(FileChannel channel) throws IOException {
        try {
            return overwrite ? channel.lock() : channel.tryLock();
        } catch (OverlappingFileLockException e) {
            // Another thread of this JVM holds the claim, which FileLock reports instead of contending
            if (!overwrite) {
                return null;
            }
            while (true) {
                try {
                    FileLock lock = channel.tryLock();
                    if (lock != null) {
                        return lock;
                    }
                } catch (OverlappingFileLockException ignored) {
                    // still held in this JVM; wait and retry
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted while waiting for the output claim", interrupted);
                }
            }
        }
    }

    private static Path lockFile(Path target) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(Targets.key(target).getBytes(StandardCharsets.UTF_8));
            String name = ".office-convert-" + HexFormat.of().formatHex(Arrays.copyOf(digest, 16)) + ".lock";
            return lockFolder().resolve(name);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    // A per-user folder under the shared temp folder: lock files of one user are never in a
    // folder another user can pre-create or squat in, and on POSIX the folder is owner-only.
    private static Path lockFolder() throws IOException {
        String user = System.getProperty("user.name", "user");
        String safe = user.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isBlank()) {
            safe = "user";
        }
        Path folder = Path.of(System.getProperty("java.io.tmpdir"), "office-convert-" + safe);
        Files.createDirectories(folder);
        try {
            Files.setPosixFilePermissions(folder, Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX file system (or a folder we may not chmod): the per-user name still applies.
        }
        return folder;
    }

    static final class Claim implements AutoCloseable {

        private final FileChannel channel;
        private final FileLock lock;
        private final Path lockFile;

        private Claim(FileChannel channel, FileLock lock, Path lockFile) {
            this.channel = channel;
            this.lock = lock;
            this.lockFile = lockFile;
        }

        @Override
        public void close() {
            try {
                lock.release();
            } catch (IOException ignored) {
                // closing the channel below releases the lock anyway
            }
            try {
                channel.close();
            } catch (IOException ignored) {
                // nothing is left to report once the conversion it guarded is done
            }
            try {
                Files.deleteIfExists(lockFile);
            } catch (IOException ignored) {
                // a leftover lock file is harmless: the next claim on it simply locks it again
            }
        }
    }

    boolean writable(Path target) {
        if (inputKeys.contains(Targets.key(target)) || same(target, inputs)) {
            return false;
        }
        return overwrite || !Files.exists(target, LinkOption.NOFOLLOW_LINKS);
    }

    void wrote(Path target) {
        produced.add(target);
        producedKeys.add(Targets.key(target));
    }

    private static boolean same(Path file, List<Path> others) {
        if (!Files.exists(file)) {
            return false;
        }
        for (Path other : others) {
            try {
                if (Files.exists(other) && Files.isSameFile(file, other)) {
                    return true;
                }
            } catch (IOException e) {
                return true;
            }
        }
        return false;
    }
}

/**
 * Copyright 2018 SPeCS.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package pt.up.fe.specs.clang;

import com.google.gson.Gson;
import pt.up.fe.specs.clang.ClangAstWebResource.ClangDumperManifest;
import pt.up.fe.specs.clang.ClangAstWebResource.ClangDumperManifestAsset;
import pt.up.fe.specs.clang.ClangAstWebResource.LocalBuild;
import pt.up.fe.specs.clang.codeparser.CodeParser;
import pt.up.fe.specs.clang.dumper.ClangAstDumper;
import pt.up.fe.specs.clang.parsers.TopLevelNodesParser;
import pt.up.fe.specs.clava.ClavaLog;
import pt.up.fe.specs.util.SpecsIo;
import pt.up.fe.specs.util.SpecsLogs;
import pt.up.fe.specs.util.SpecsSystem;
import pt.up.fe.specs.util.providers.FileResourceProvider;
import pt.up.fe.specs.util.system.ProcessOutputAsString;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class ClangResources {

    private static final Map<String, CachedClangFiles> CLANG_FILES_CACHE = new ConcurrentHashMap<>();
    private static final String CLANG_CACHE_FOLDERNAME = "clang-dumper";
    private static final String RELEASES_FOLDERNAME = "releases";
    private static final String INCLUDES_FOLDERNAME = "includes";
    private static final String ENTRYPOINTS_FILENAME = "entrypoints.json";
    private static final Set<String> INCLUDE_FLAGS = Set.of("-cxx-isystem", "-idirafter");
    // Excludes shell metacharacters, since processes are launched through 'cmd /c' on Windows
    private static final Pattern INCLUDE_DIRECTORY = Pattern.compile("[A-Za-z0-9_+./-]+");
    private static final Duration STALE_CACHE_MAX_AGE = Duration.ofDays(60);

    private static final Map<String, Boolean> HAS_LIBC = new ConcurrentHashMap<>();

    private final CodeParser options;

    public ClangResources(CodeParser options) {
        this.options = options;
    }

    public static boolean isBuiltinCudaSupported() {
        return CudaResources.isSupportedPlatform();
    }

    public File getBuiltinCudaLib() {
        return CudaResources.getBuiltinCudaLib(options.get(CodeParser.DUMPER_FOLDER).toPath());
    }

    public ClangFiles getClangFiles(LibcMode requestedLibcMode) {

        var source = ClangAstWebResource.getDumperSource();
        var useBuiltinCuda = options.get(CodeParser.CUDA_PATH).equalsIgnoreCase(CodeParser.getBuiltinOption());
        var forceSystemLibc = source instanceof LocalBuild || ClangAstDumper.usePlugin();

        if (source instanceof LocalBuild localBuild) {
            var clangExecutable = getLocalExecutable(localBuild.folder());
            var libcMode = resolveLibcMode(clangExecutable, requestedLibcMode, forceSystemLibc);
            var systemResourceDir = libcMode == LibcMode.SYSTEM && useBuiltinCuda
                    ? findSystemClangResourceDir(null)
                    : null;
            return new ClangFiles(clangExecutable, List.of(), systemResourceDir, libcMode);
        }

        var resourceFolder = getClangResourceFolder();
        var manifest = ClangAstWebResource.getManifest(resourceFolder);
        File clangExecutable = prepareExecutable(manifest, resourceFolder);
        var libcMode = resolveLibcMode(clangExecutable, requestedLibcMode, forceSystemLibc);
        var key = libcMode.name() + "_" + useBuiltinCuda + "_" + source + "_" + resourceFolder.getAbsolutePath();
        var cached = CLANG_FILES_CACHE.get(key);
        if (isUsable(cached)) {
            SpecsLogs.debug(() -> "Using cached version of Clang files: " + cached.files());
            return cached.files();
        }

        if (cached != null) {
            CLANG_FILES_CACHE.remove(key, cached);
        }

        var includes = prepareIncludes(manifest, libcMode);
        var systemResourceDir = libcMode == LibcMode.SYSTEM && useBuiltinCuda
                ? prepareSystemClangResourceDir(manifest)
                : null;

        if (useBuiltinCuda) {
            getBuiltinCudaLib();
        }

        touchUse(resourceFolder, includes.extractedFolder());
        updateLastUsedAndCleanupStaleVersions(resourceFolder, includes.extractedFolder());

        var newFiles = new CachedClangFiles(new ClangFiles(clangExecutable, includes.flags(), systemResourceDir,
                libcMode),
                includes.extractedFolder());
        var existingFiles = CLANG_FILES_CACHE.putIfAbsent(key, newFiles);
        var selectedFiles = existingFiles == null ? newFiles : existingFiles;
        touchUse(resourceFolder, selectedFiles.includesFolder());
        SpecsLogs.debug(() -> "Using downloaded version of Clang files: " + selectedFiles.files());
        return selectedFiles.files();
    }

    static LibcMode resolveLibcMode(File clangExecutable, LibcMode requestedLibcMode, boolean forceSystem) {
        Objects.requireNonNull(clangExecutable, "clangExecutable");
        Objects.requireNonNull(requestedLibcMode, "requestedLibcMode");

        if (forceSystem) {
            return LibcMode.SYSTEM;
        }

        return switch (requestedLibcMode) {
            case AUTO -> useBuiltinLibc(clangExecutable, requestedLibcMode)
                    ? LibcMode.BUILTIN_AND_LIBC
                    : LibcMode.SYSTEM;
            case BUILTIN_AND_LIBC, SYSTEM -> requestedLibcMode;
        };
    }

    private boolean isUsable(CachedClangFiles cached) {
        if (cached == null) {
            return false;
        }

        return CacheFiles.withMaintenanceLock(getClangCacheRoot().toPath(), () -> {
            if (!cached.files().clangExecutable().isFile()) {
                return false;
            }

            if (cached.files().systemResourceDir() != null
                    && !cached.files().systemResourceDir().isDirectory()) {
                return false;
            }

            var includesFolder = cached.includesFolder();
            if (includesFolder == null) {
                return true;
            }

            if (!includesFolder.exists()) {
                return false;
            }

            useCachedFolder(includesFolder, ClangResources::getIncludeFlags);
            return true;
        });
    }

    private void touchUse(File resourceFolder, File includesFolder) {
        CacheFiles.withMaintenanceLock(getClangCacheRoot().toPath(), () -> {
            CacheFiles.touch(resourceFolder.toPath());
            if (includesFolder != null) {
                CacheFiles.touch(includesFolder.toPath());
            }
        });
    }

    static File getLocalExecutable(File buildFolder) {
        if (!buildFolder.isDirectory()) {
            throw new RuntimeException("Local clang-dumper build directory does not exist: '" + buildFolder + "'");
        }

        String filename;
        if (ClangAstDumper.usePlugin()) {
            filename = System.mapLibraryName("plugin");
        } else {
            filename = SupportedPlatform.getCurrentPlatform().isWindows() ? "tool.exe" : "tool";
        }

        var executable = new File(buildFolder, filename);
        if (!executable.isFile()) {
            throw new RuntimeException("Could not find local clang-dumper "
                    + (ClangAstDumper.usePlugin() ? "plugin" : "tool") + " '" + executable + "'");
        }

        SpecsLogs.info("Using local clang-dumper build: " + executable);
        return executable;
    }

    private File prepareExecutable(ClangDumperManifest manifest, File resourceFolder) {
        var kind = ClangAstDumper.usePlugin() ? "plugin" : "tool";
        var filename = ClangAstDumper.usePlugin() ? "libplugin.so"
                : SupportedPlatform.getCurrentPlatform().isWindows() ? "clang-dumper.exe" : "clang-dumper";

        var asset = getCurrentAsset(manifest, kind);
        var folder = installArchive(getClangCacheRoot(), new File(resourceFolder, kind), asset,
                ClangAstWebResource.getAssetResource(asset), unpacked -> {
                    if (!new File(unpacked, filename).isFile()) {
                        throw new RuntimeException("Could not find '" + filename + "' in '" + unpacked + "'");
                    }
                });

        return new File(folder, filename);
    }

    public File getClangResourceFolder() {
        var cacheFolder = getClangCacheRoot();
        return CacheFiles.withMaintenanceLock(cacheFolder.toPath(), () -> {
            var releaseFolder = SpecsIo.mkdir(getReleasesFolder(), ClangAstWebResource.getReleaseTag());
            CacheFiles.touch(releaseFolder.toPath());
            return releaseFolder;
        });
    }

    /**
     * The shared cache root for Clava's downloaded resources, following the
     * operating system's user cache conventions.
     *
     * <p>
     * This is the default for {@link CodeParser.DUMPER_FOLDER} and is shared by
     * every frontend (e.g., Java callers and Clava-JS), so downloaded clang-dumper
     * releases, includes and CUDA resources are reused across entry points.
     * Frontends must not override this root; separate resources add their own
     * namespace below it (e.g., 'clang-dumper').
     *
     * @return the existing or newly created cache folder
     */
    public static File getDefaultCacheFolder() {
        return SpecsIo.mkdir(new File(SpecsIo.getOsCacheFolder(), "@specs-feup/clava"));
    }

    private File getReleasesFolder() {
        return SpecsIo.mkdir(getClangCacheRoot(), RELEASES_FOLDERNAME);
    }

    private File getIncludesRoot() {
        return new File(getClangCacheRoot(), INCLUDES_FOLDERNAME);
    }

    private File getClangCacheRoot() {
        return new File(options.get(CodeParser.DUMPER_FOLDER), CLANG_CACHE_FOLDERNAME);
    }

    static File getSharedIncludesFolder(File cacheFolder, String sha256) {
        return new File(new File(cacheFolder, INCLUDES_FOLDERNAME), sha256.toLowerCase(Locale.ROOT));
    }

    public static boolean useBuiltinLibc(File clangExecutable, LibcMode libcMode) {
        return switch (libcMode) {
            case AUTO -> !hasLibC(clangExecutable);
            case BUILTIN_AND_LIBC -> true;
            case SYSTEM -> false;
        };
    }

    private static boolean hasLibC(File clangExecutable) {
        var executableKey = SpecsIo.getCanonicalPath(clangExecutable);
        return HAS_LIBC.computeIfAbsent(executableKey, ignored -> detectLibC(clangExecutable));
    }

    private static boolean detectLibC(File clangExecutable) {
        File clangTest = SpecsIo.getTempFolder("clang_ast_test_" + UUID.randomUUID());

        try {
            var testFiles = List.of(
                    ClangAstResource.TEST_INCLUDES_C.write(clangTest),
                    ClangAstResource.TEST_INCLUDES_CPP.write(clangTest));

            boolean needsLib = false;
            for (var testFile : testFiles) {
                var output = runClangAstDumper(clangExecutable, testFile);

                if (output.getReturnValue() != 0) {
                    ClavaLog.info("Problems while running dumper to test if libc/libcxx is needed");
                    needsLib = true;
                    break;
                }

                if (testFile.getName().endsWith(".cpp")
                        && !output.getOutput().contains(TopLevelNodesParser.getTopLevelNodesHeader())) {
                    needsLib = true;
                    break;
                }
            }

            if (needsLib) {
                ClavaLog.debug("Could not find system libc/libcxx");
            } else {
                ClavaLog.debug("Detected system's libc and libcxx");
            }

            return !needsLib;
        } finally {
            SpecsIo.deleteFolder(clangTest);
        }
    }

    private static ProcessOutputAsString runClangAstDumper(File clangExecutable, File testFile) {
        List<String> arguments = List.of(clangExecutable.getAbsolutePath(), testFile.getAbsolutePath(), "--");
        return SpecsSystem.runProcess(arguments, true, false);
    }

    private PreparedIncludes prepareIncludes(ClangDumperManifest manifest, LibcMode libcMode) {
        if (libcMode == LibcMode.SYSTEM) {
            return new PreparedIncludes(List.of(), null);
        }

        var extractedFolder = prepareIncludesFolder(manifest);
        var includeFlags = getIncludeFlags(extractedFolder);
        SpecsLogs.debug(() -> "Include flags: " + includeFlags);

        return new PreparedIncludes(includeFlags, extractedFolder);
    }

    private File prepareSystemClangResourceDir(ClangDumperManifest manifest) {
        var executableKind = ClangAstDumper.usePlugin() ? "plugin" : "tool";
        var llvmMajor = getCurrentAsset(manifest, executableKind).llvm_major();
        return findSystemClangResourceDir(llvmMajor);
    }

    private File findSystemClangResourceDir(Integer llvmMajor) {
        var commandNames = getSystemClangCommandNames(llvmMajor);
        for (var commandName : commandNames) {
            final ProcessOutputAsString output;
            try {
                output = SpecsSystem.runProcess(List.of(commandName, "-print-resource-dir"), true, false);
            } catch (RuntimeException e) {
                continue;
            }

            if (output.getReturnValue() != 0 || output.getStdOut() == null) {
                continue;
            }

            var resourceDir = new File(output.getStdOut().trim());
            if (isSystemClangResourceDir(resourceDir, llvmMajor)) {
                SpecsLogs.debug(() -> "Using system Clang resource directory '"
                        + resourceDir.getAbsolutePath() + "'");
                return resourceDir;
            }
        }

        var expectedVersion = llvmMajor == null ? "the local clang-dumper build's version"
                : "LLVM " + llvmMajor;
        var installHint = llvmMajor == null ? "clang++" : "clang++-" + llvmMajor;
        throw new RuntimeException("Could not find a system Clang resource directory for SYSTEM mode with built-in CUDA"
                + " on host '" + SupportedPlatform.getCurrentPlatform() + "' (expected " + expectedVersion
                + "). Tried: " + commandNames
                + ". SYSTEM mode does not bundle Clang's CUDA wrapper headers, so a matching system Clang"
                + " installation is required: install '" + installHint + "' (e.g. 'apt install " + installHint
                + "' or 'brew install llvm'), or set the libc mode to 'builtin' to use the bundled includes"
                + " instead of the system libc");
    }

    private static List<String> getSystemClangCommandNames(Integer llvmMajor) {
        var suffix = SupportedPlatform.getCurrentPlatform().isWindows() ? ".exe" : "";
        if (llvmMajor == null) {
            return List.of("clang++" + suffix);
        }

        return List.of("clang++-" + llvmMajor + suffix, "clang++" + suffix);
    }

    private static boolean isSystemClangResourceDir(File resourceDir, Integer llvmMajor) {
        if (!resourceDir.isDirectory() || !new File(resourceDir, "include").isDirectory()) {
            return false;
        }

        return llvmMajor == null || resourceDir.getName().equals(Integer.toString(llvmMajor));
    }

    private File prepareIncludesFolder(ClangDumperManifest manifest) {
        var asset = getCurrentAsset(manifest, "includes");
        return installArchive(getClangCacheRoot(), getSharedIncludesFolder(getClangCacheRoot(), asset.sha256()), asset,
                ClangAstWebResource.getAssetResource(asset), ClangResources::getIncludeFlags);
    }

    /**
     * Downloads, verifies and unpacks a release archive, or reuses the folder if it was already published.
     *
     * @param validator throws an exception if the unpacked folder is not usable
     */
    static File installArchive(File cacheFolder, File destination, ClangDumperManifestAsset asset,
                               FileResourceProvider archiveResource, Consumer<File> validator) {
        var existingFolder = useExistingFolder(cacheFolder, destination, validator);
        if (existingFolder != null) {
            return existingFolder;
        }

        var parent = destination.getParentFile().toPath();
        CacheFiles.deleteUnlockedStagingLocks(cacheFolder.toPath(), parent);
        var stagingFolder = CacheFiles.createStagingDirectory(cacheFolder.toPath(), parent,
                "." + destination.getName() + ".tmp-");
        try {
            var downloadFolder = CacheFiles.createTemporaryDirectory(stagingFolder.path(), ".download-");
            try {
                var archive = archiveResource.write(downloadFolder.toFile());
                if (archive == null || !archive.isFile()) {
                    throw new RuntimeException("Could not download clang-dumper asset '" + asset.filename() + "'");
                }

                if (!CacheFiles.hasExpectedSha256(archive, asset.sha256())) {
                    throw new RuntimeException("Downloaded clang-dumper asset '" + asset.filename()
                            + "' does not match expected SHA-256 '" + asset.sha256() + "'");
                }

                CacheFiles.extractTarXz(archive, stagingFolder.path());
            } catch (IOException e) {
                throw new UncheckedIOException("Could not unpack clang-dumper asset '" + asset.filename() + "'", e);
            } finally {
                CacheFiles.delete(downloadFolder);
            }

            validator.accept(stagingFolder.path().toFile());
            CacheFiles.publish(stagingFolder.path(), destination.toPath());
            existingFolder = useExistingFolder(cacheFolder, destination, validator);
            if (existingFolder == null) {
                throw new RuntimeException("Published clang-dumper asset disappeared: '" + destination + "'");
            }

            return existingFolder;
        } finally {
            try {
                CacheFiles.delete(stagingFolder.path());
            } finally {
                stagingFolder.close();
            }
        }
    }

    private static File useExistingFolder(File cacheFolder, File folder, Consumer<File> validator) {
        if (!folder.exists()) {
            return null;
        }

        return CacheFiles.withMaintenanceLock(cacheFolder.toPath(), () -> {
            if (!folder.exists()) {
                return null;
            }

            useCachedFolder(folder, validator);
            return folder;
        });
    }

    /** Refreshes the last use of a published folder. Must run under the maintenance lock. */
    private static void useCachedFolder(File folder, Consumer<File> validator) {
        CacheFiles.touch(folder.toPath());
        try {
            validator.accept(folder);
        } catch (RuntimeException e) {
            throw new RuntimeException("Invalid clang-dumper cache directory '" + folder.getAbsolutePath()
                    + "'; delete this directory manually to regenerate", e);
        }
    }

    /**
     * Reads the ordered Clang flags of an extracted includes archive.
     *
     * <p>
     * The contents of 'entrypoints.json' become arguments of the dumper, so they are not trusted. Each entry must be
     * an allowed include flag and an existing directory inside the archive, with a name that is safe in a shell. The
     * directory is passed as a resolved absolute path, so it cannot be read as another option.
     *
     * @return alternating flags and absolute directories, in the order Clang must search them
     */
    static List<String> getIncludeFlags(File extractedFolder) {
        if (!extractedFolder.isDirectory()) {
            throw new RuntimeException("Could not find extracted clang-dumper includes folder '" + extractedFolder + "'");
        }

        var entrypointsFile = new File(extractedFolder, ENTRYPOINTS_FILENAME);
        if (!entrypointsFile.isFile()) {
            throw new RuntimeException("Could not find include archive entrypoints file '" + entrypointsFile + "'");
        }

        var entrypoints = new Gson().fromJson(SpecsIo.read(entrypointsFile), String[][].class);
        if (entrypoints == null) {
            throw new RuntimeException("Include archive entrypoints file is empty: '" + entrypointsFile + "'");
        }

        var includeFlags = new ArrayList<String>();
        try {
            var root = extractedFolder.toPath().toRealPath();
            for (var entrypoint : entrypoints) {
                if (entrypoint == null || entrypoint.length != 2 || entrypoint[1] == null
                        || !INCLUDE_FLAGS.contains(entrypoint[0])
                        || !INCLUDE_DIRECTORY.matcher(entrypoint[1]).matches()) {
                    throw new RuntimeException("Invalid include archive entrypoint: " + Arrays.toString(entrypoint));
                }

                // Resolves symbolic links, so that a link cannot lead outside the archive
                var includeFolder = root.resolve(entrypoint[1]).toRealPath();
                if (!includeFolder.startsWith(root) || !Files.isDirectory(includeFolder)) {
                    throw new RuntimeException("Include archive entrypoint is not a usable directory: '"
                            + entrypoint[1] + "'");
                }

                includeFlags.add(entrypoint[0]);
                includeFlags.add(includeFolder.toString());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not resolve include archive entrypoints of '" + extractedFolder + "'",
                    e);
        }

        return includeFlags;
    }

    private ClangDumperManifestAsset getCurrentAsset(ClangDumperManifest manifest, String kind) {
        var platform = getManifestPlatform();
        var arch = getManifestArch(platform);
        return manifest.getAsset(platform, arch, kind);
    }

    private void updateLastUsedAndCleanupStaleVersions(File resourceFolder, File includesFolder) {
        var now = Instant.now();
        touchUse(resourceFolder, includesFolder);
        deleteStaleVersions(now, resourceFolder, includesFolder);
    }

    void deleteStaleVersions(Instant now, File currentVersionFolder) {
        deleteStaleVersions(now, currentVersionFolder, null);
    }

    private void deleteStaleVersions(Instant now, File currentVersionFolder, File currentIncludesFolder) {
        var cutoff = now.minus(STALE_CACHE_MAX_AGE);
        var cacheRoot = getClangCacheRoot().toPath();
        try {
            CacheFiles.deleteStaleDirectories(cacheRoot, getReleasesFolder().toPath(), cutoff,
                    currentVersionFolder.toPath());
            CacheFiles.deleteStaleDirectories(cacheRoot, getIncludesRoot().toPath(), cutoff,
                    currentIncludesFolder == null ? null : currentIncludesFolder.toPath());
            CacheFiles.deleteUnlockedStagingLocks(cacheRoot, currentVersionFolder.toPath());
            CacheFiles.deleteUnlockedStagingLocks(cacheRoot, getIncludesRoot().toPath());
        } catch (RuntimeException e) {
            SpecsLogs.warn("Could not clean stale clang-dumper cache resources", e);
        }
    }

    private static String getManifestPlatform() {
        var platform = SupportedPlatform.getCurrentPlatform();

        if (platform.isLinux()) {
            return "linux";
        }

        if (platform.isMacOs()) {
            return "macos";
        }

        if (platform.isWindows()) {
            return "windows";
        }

        throw new RuntimeException("Unsupported platform: " + platform);
    }

    private static String getManifestArch(String platform) {
        var osArch = System.getProperty("os.arch").toLowerCase();

        if (osArch.equals("amd64") || osArch.equals("x86_64")) {
            return platform.equals("windows") ? "x86_64" : "x64";
        }

        if (osArch.equals("aarch64") || osArch.equals("arm64")) {
            return "arm64";
        }

        throw new RuntimeException("Unsupported architecture for clang-dumper: " + osArch);
    }

    private record PreparedIncludes(List<String> flags, File extractedFolder) {
    }

    private record CachedClangFiles(ClangFiles files, File includesFolder) {
    }
}

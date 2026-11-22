package pt.up.fe.specs.clava.weaver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lara.interpreter.joptions.config.interpreter.LaraiKeys;
import org.lara.interpreter.joptions.keys.FileList;
import org.suikasoft.jOptions.Interfaces.DataStore;

import pt.up.fe.specs.clang.codeparser.ClavaParserException;
import pt.up.fe.specs.clang.codeparser.ParallelCodeParser;
import pt.up.fe.specs.clava.ClavaNode;
import pt.up.fe.specs.clava.ClavaOptions;
import pt.up.fe.specs.clava.ast.extra.App;
import pt.up.fe.specs.clava.ast.pragma.ClavaData;
import pt.up.fe.specs.clava.language.Standard;
import pt.up.fe.specs.clava.utils.ExternalDependencies;
import pt.up.fe.specs.clava.weaver.options.CxxWeaverOption;

import pt.up.fe.specs.util.SpecsIo;

/**
 * Closing a weaver must not delete directories relative to the working
 * directory, even when they use names formerly used by the weaver for temporary
 * folders.
 */
public class CxxWeaverCloseTest {

    @TempDir
    Path outputRoot;

    @Test
    void failedBeginClearsSessionBeforeRetry() {
        var weaver = new LifecycleWeaver();
        var options = options();
        weaver.failBegin = true;
        try {
            assertEquals("begin failed", assertThrows(IllegalStateException.class,
                    () -> weaver.run(new String[] { "first.cpp" }, new String[] { "int sample(void) { return 0; }" }, options)).getMessage());
            assertCleanRetry(weaver, options);
        } finally {
            weaver.end();
        }
    }

    @Test
    void failedEndClearsSessionBeforeRetry() {
        var weaver = new LifecycleWeaver();
        var options = options();
        options.set(CxxWeaverOption.CHECK_SYNTAX, true);
        options.set(ParallelCodeParser.CONTINUE_ON_PARSING_ERRORS, false);
        try {
            weaver.run(new String[] { "first.cpp" }, new String[] { "int sample(void) { return 0; }" }, options);
            var app = weaver.getApp();
            app.getTranslationUnits().getFirst().addChild(app.getContext().getFactory().literalDecl("int broken = ;"));
            assertThrows(ClavaParserException.class, weaver::end);
            assertCleanRetry(weaver, options);
        } finally {
            weaver.end();
        }
    }

    @Test
    void sequentialRunsRestoreCallerWorkspaceAndExplicitStandard() throws IOException {
        var weaver = new CxxWeaver();
        var options = options();
        var source = Files.writeString(outputRoot.resolve("original.c"), "int original;").toFile();
        var originals = FileList.newInstance(source);
        options.set(LaraiKeys.WORKSPACE_FOLDER, originals);
        options.set(ClavaOptions.STANDARD, Standard.C99);
        try {
            weaver.run(new String[] { "one.c" }, new String[] { "int one;" }, options);
            var firstTemporarySource = options.get(LaraiKeys.WORKSPACE_FOLDER).getFiles().getFirst();
            weaver.run(new String[] { "two.c" }, new String[] { "int two;" }, options);
            assertFalse(firstTemporarySource.exists());
            var secondTemporarySource = options.get(LaraiKeys.WORKSPACE_FOLDER).getFiles().getFirst();
            weaver.end();
            assertFalse(secondTemporarySource.exists());
            assertEquals(originals, options.get(LaraiKeys.WORKSPACE_FOLDER));
            assertEquals(Standard.C99, options.get(ClavaOptions.STANDARD));
        } finally {
            weaver.end();
        }
    }

    private DataStore options() {
        var options = DataStore.newInstance(CxxWeaver.getWeaverDefinition());
        options.set(LaraiKeys.OUTPUT_FOLDER, outputRoot.toFile());
        options.set(CxxWeaverOption.DISABLE_CODE_GENERATION, true);
        return options;
    }

    private static void assertCleanRetry(LifecycleWeaver weaver, DataStore options) {
        var failedApp = weaver.lastApp;
        var dependencies = weaver.lastDependencies;
        assertTrue(weaver.getAppTry().isEmpty());
        assertTrue(dependencies.closed);
        assertNull(ClavaData.getCacheData(failedApp));
        assertNull(ClavaData.getCacheData(weaver.detached));
        assertFalse(options.hasValue(LaraiKeys.WORKSPACE_FOLDER));
        assertFalse(options.hasValue(ClavaOptions.STANDARD));
        weaver.failBegin = false;
        weaver.run(new String[] { "second.c" }, new String[] { "int sample(void) { return 0; }" }, options);
        assertNotSame(failedApp.getContext(), weaver.getContex());
        assertEquals(1, weaver.getContex().getStackSize());
        assertEquals(Standard.C99, weaver.getStandard());
    }

    private static final class LifecycleWeaver extends CxxWeaver {
        private App lastApp;
        private TestDependencies lastDependencies;
        private ClavaNode detached;
        private boolean failBegin;

        @Override
        public App createApp(List<File> sources, List<String> parserOptions) {
            var app = super.createApp(sources, parserOptions);
            lastApp = app;
            lastDependencies = new TestDependencies();
            app.set(App.EXTERNAL_DEPENDENCIES, lastDependencies);
            app.getExternalDependencies();
            ClavaData.setData(app, "{}");
            detached = app.getContext().getFactory().literalDecl("int detached;");
            ClavaData.setData(detached, "{}");
            if (failBegin) {
                throw new IllegalStateException("begin failed");
            }
            return app;
        }

    }

    private static final class TestDependencies extends ExternalDependencies {
        private boolean closed;

        @Override
        public void close() {
            super.close();
            closed = true;
        }
    }

    @Test
    public void testCloseDoesNotDeleteCwdFolders() throws IOException {
        File sentinelWoven = new File("__clava_woven", "sentinel.txt");
        File sentinelSrc = new File("__clava_src", "sentinel.txt");
        try {
            SpecsIo.write(sentinelWoven, "user content");
            SpecsIo.write(sentinelSrc, "user content");

            new CxxWeaver().close();

            assertTrue(sentinelWoven.isFile(), "close() deleted an unrelated '__clava_woven' folder");
            assertTrue(sentinelSrc.isFile(), "close() deleted an unrelated '__clava_src' folder");
            assertEquals("user content", SpecsIo.read(sentinelWoven));
            assertEquals("user content", SpecsIo.read(sentinelSrc));
        } finally {
            Files.deleteIfExists(sentinelWoven.toPath());
            Files.deleteIfExists(sentinelSrc.toPath());
            Files.deleteIfExists(sentinelSrc.getParentFile().toPath());
            Files.deleteIfExists(sentinelWoven.getParentFile().toPath());
        }
    }
}

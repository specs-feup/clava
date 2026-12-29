package pt.up.fe.specs.clang.codeparser;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import pt.up.fe.specs.clang.ClangFiles;
import pt.up.fe.specs.clang.LibcMode;

class ClavaParserExceptionTest {

    @Test
    @EnabledOnOs({ OS.LINUX, OS.MAC })
    void messageIsAvailableWhenDumperCannotBeStarted(@TempDir Path folder) throws IOException {
        // Has content, but no execution permission
        var dumper = Files.writeString(folder.resolve("dumper"), "not a program").toFile();
        var exception = new ClavaParserException(List.of(),
                new ClangFiles(dumper, List.of(), null, LibcMode.SYSTEM, null));

        var message = exception.getMessage();

        assertTrue(message.contains("Could not execute the dumper binary"), message);
        assertTrue(message.contains(dumper.getAbsolutePath()), message);
    }
}

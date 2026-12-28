/**
 * Copyright 2026 SPeCS.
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

package pt.up.fe.specs.clang.parser.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import pt.up.fe.specs.clang.codeparser.CodeParser;
import pt.up.fe.specs.clang.codeparser.ParallelCodeParser;
import pt.up.fe.specs.clava.ast.extra.App;
import pt.up.fe.specs.util.SpecsIo;
import pt.up.fe.specs.util.SpecsSystem;

/**
 * Tests files whose dumper step fails, as opposed to files with C/C++ errors. A missing CUDA folder makes the step fail
 * only for the .cu file.
 */
public class DumperFailureTest {

    @TempDir
    Path tempFolder;

    private File validFile;
    private File failingFile;
    private CodeParser parser;

    @BeforeEach
    public void setUp() {
        SpecsSystem.programStandardInit();

        failingFile = tempFolder.resolve("failing.cu").toFile();
        SpecsIo.write(failingFile, "void failing() {}\n");
        validFile = tempFolder.resolve("valid.cpp").toFile();
        SpecsIo.write(validFile, "void valid() {}\n");

        parser = CodeParser.newInstance();
        parser.set(CodeParser.CUDA_PATH, tempFolder.resolve("missing-cuda").toString());
    }

    private App parse() {
        return parser.parse(List.of(failingFile, validFile), List.of("-std=c++11"));
    }

    @Test
    public void failureStopsParsingAndNamesTheFile() {
        var exception = assertThrows(RuntimeException.class, this::parse);

        assertTrue(exception.getMessage().contains(failingFile.getName()), exception.getMessage());
    }

    @Test
    public void failingFileIsSkippedWhenContinuingOnParsingErrors() {
        parser.set(ParallelCodeParser.CONTINUE_ON_PARSING_ERRORS, true);

        App app = parse();

        assertEquals(List.of(failingFile), app.get(App.IGNORED_FILES));
        assertEquals(List.of(validFile), app.getTranslationUnits().stream().map(tUnit -> tUnit.getFile()).toList());
    }
}

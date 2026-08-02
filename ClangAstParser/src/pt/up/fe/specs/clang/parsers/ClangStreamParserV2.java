/**
 * Copyright 2018 SPeCS.
 * 
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * 
 * http://www.apache.org/licenses/LICENSE-2.0
 * 
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package pt.up.fe.specs.clang.parsers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.suikasoft.jOptions.streamparser.LineStreamParser;
import org.suikasoft.jOptions.streamparser.LineStreamWorker;

import pt.up.fe.specs.clang.dumper.ClangAstData;
import pt.up.fe.specs.clang.version.Clang_3_8;
import pt.up.fe.specs.clava.context.ClavaContext;
import pt.up.fe.specs.util.SpecsCheck;

public class ClangStreamParserV2 {

    private final static String HEADER_WARNING_PREFIX = "error: invalid argument '";
    private final static String HEADER_WARNING_SUFFIX = "' not allowed with 'C'";

    private static final List<Supplier<Collection<LineStreamWorker<ClangAstData>>>> WORKER_GROUP_SUPPLIERS;
    static {
        WORKER_GROUP_SUPPLIERS = new ArrayList<>();
        addWorkerGroup(() -> List.of(
                new ClavaNodeParser(Clang_3_8.newClassesService()),
                new VisitedChildrenParser(),
                new IdToFilenameParser(),
                new IncludesParser(),
                new PragmasLocationsParser(),
                new LanguageParser()));
        addWorkerGroup(TopLevelNodesParser::getWorkers);
        addWorkerGroup(NodeDataParser::getWorkers);
        addWorkerGroup(VisitingChildrenCheck::getWorkers);
    }

    private static void addWorkerGroup(Supplier<Collection<LineStreamWorker<ClangAstData>>> workerSupplier) {
        WORKER_GROUP_SUPPLIERS.add(workerSupplier);
    }

    // public static LineStreamParserV2 newInstance(List<String> arguments) {
    public static LineStreamParser<ClangAstData> newInstance(ClavaContext context) {
        ClangAstData clangParserData = new ClangAstData();
        clangParserData.set(ClangAstData.CONTEXT, context);
        Map<String, LineStreamWorker<ClangAstData>> workers = newWorkers();

        LineStreamParser<ClangAstData> streamParser = LineStreamParser.newInstance(clangParserData, workers);
        streamParser.setLineIgnore(ClangStreamParserV2::ignoreLine);

        return streamParser;
    }

    static Map<String, LineStreamWorker<ClangAstData>> newWorkers() {
        Map<String, LineStreamWorker<ClangAstData>> workers = new HashMap<>();
        for (var workerGroupSupplier : WORKER_GROUP_SUPPLIERS) {
            for (var worker : workerGroupSupplier.get()) {
                workers.put(worker.getId(), worker);
            }
        }

        return workers;
    }

    private static boolean ignoreLine(String line) {
        if (line.startsWith(HEADER_WARNING_PREFIX)) {
            SpecsCheck.checkArgument(line.endsWith(HEADER_WARNING_SUFFIX),
                    () -> "Expected line to end with '" + HEADER_WARNING_SUFFIX + "': " + line);

            return true;
        }

        // Rule for #pragma once in header files
        if (line.endsWith("warning: #pragma once in main file [-Wpragma-once-outside-header]")) {
            return true;
        }
        if (line.trim().equals("^")) {
            return true;
        }
        if (line.equals("#pragma once")) {
            return true;
        }

        return false;
    }
}

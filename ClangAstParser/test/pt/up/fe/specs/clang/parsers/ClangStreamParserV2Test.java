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

package pt.up.fe.specs.clang.parsers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.util.Map;

import org.junit.jupiter.api.Test;

import pt.up.fe.specs.clang.dumper.ClangAstData;
import org.suikasoft.jOptions.streamparser.LineStreamWorker;

class ClangStreamParserV2Test {

    @Test
    void createsIndependentWorkerInstancesForEachParser() {
        Map<String, LineStreamWorker<ClangAstData>> first = ClangStreamParserV2.newWorkers();
        Map<String, LineStreamWorker<ClangAstData>> second = ClangStreamParserV2.newWorkers();

        assertEquals(first.keySet(), second.keySet());
        first.forEach((id, worker) -> assertNotSame(worker, second.get(id), id));
    }
}

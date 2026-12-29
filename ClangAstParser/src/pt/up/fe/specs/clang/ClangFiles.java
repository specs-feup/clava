/**
 * Copyright 2020 SPeCS.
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

import java.io.File;
import java.util.List;
import java.util.Objects;

/**
 * @param llvmMajor LLVM version of the dumper, or null if it is a local build
 */
public record ClangFiles(File clangExecutable, List<String> builtinIncludeFlags, File systemResourceDir,
                         LibcMode libcMode, Integer llvmMajor) {

    public ClangFiles {
        Objects.requireNonNull(libcMode, "libcMode");
        if (libcMode == LibcMode.AUTO) {
            throw new IllegalArgumentException("Clang files must use a concrete libc mode");
        }
    }
}

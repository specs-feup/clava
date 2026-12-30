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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import pt.up.fe.specs.clava.ClavaNode;
import pt.up.fe.specs.clava.ast.DummyNode;
import pt.up.fe.specs.clava.ast.expr.CXXMemberCallExpr;
import pt.up.fe.specs.clava.ast.expr.CallExpr;
import pt.up.fe.specs.clava.context.ClavaContext;

public class NodeKeysTest {

    /**
     * Dummy nodes share a Java class, but keep the store definition of the node they stand for.
     */
    @Test
    public void keysWithNodesDependOnStoreDefinition() {
        var call = dummy(CallExpr.class);
        var memberCall = dummy(CXXMemberCallExpr.class);

        assertFalse(call.getAllKeysWithNodes().contains(CXXMemberCallExpr.METHOD_DECL));
        assertTrue(memberCall.getAllKeysWithNodes().contains(CXXMemberCallExpr.METHOD_DECL));
    }

    private static ClavaNode dummy(Class<? extends ClavaNode> nodeClass) {
        var data = new ClavaContext().getFactory().newDataStore(nodeClass);
        return DummyNode.newInstance(nodeClass, data, List.of());
    }
}

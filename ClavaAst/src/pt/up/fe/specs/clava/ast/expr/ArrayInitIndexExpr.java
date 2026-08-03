/**
 * Copyright 2019 SPeCS.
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

package pt.up.fe.specs.clava.ast.expr;

import java.util.Collection;

import org.suikasoft.jOptions.Interfaces.DataStore;

import pt.up.fe.specs.clava.ClavaLog;
import pt.up.fe.specs.clava.ClavaNode;

/**
 * Represents the index of the current element of an array being initialized by an ArrayInitLoopExpr.
 * 
 * This can only appear within the subexpression of an ArrayInitLoopExpr.
 * 
 * @author JoaoBispo
 *
 */
public class ArrayInitIndexExpr extends Expr {

    public ArrayInitIndexExpr(DataStore data, Collection<? extends ClavaNode> children) {
        super(data, children);
    }

    @Override
    public String getCode() {
        if (!hasChildren()) {
            return "";
        }
        ClavaLog.debug("Array initialization index children: " + getChildren());
        return super.getCode();
    }

}

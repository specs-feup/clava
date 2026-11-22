/**
 * Copyright 2021 SPeCS.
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

package pt.up.fe.specs.clava.ast.pragma;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;

import org.suikasoft.jOptions.Datakey.DataKey;
import org.suikasoft.jOptions.Datakey.KeyFactory;

import pt.up.fe.specs.clava.ClavaNode;
import pt.up.fe.specs.clava.ClavaNodes;
import pt.up.fe.specs.clava.context.ClavaContext;
import pt.up.fe.specs.util.stringsplitter.StringSplitter;
import pt.up.fe.specs.util.stringsplitter.StringSplitterRules;
import pt.up.fe.specs.util.treenode.NodeInsertUtils;

/**
 * Methods related with the #pragma clava data
 * 
 * @author JBispo
 *
 */
public class ClavaData {

    public static final String KEYWORD_DATA = "data";

    /**
     * Node ids are unique only inside one ClavaContext. Keeping the historical
     * id-based cache within a context preserves data across AST copies while
     * preventing independent WeaverEngine instances from sharing entries.
     */
    private static final DataKey<Map<String, String>> CACHE = KeyFactory
            .generic("clavaDataCache", () -> new HashMap<String, String>());

    private static ClavaContext getCacheOwner(ClavaNode node) {
        // AST snapshots copy nodes but keep their origin.
        return node.getOrigin().getContext();
    }

    public static synchronized boolean hasData(ClavaNode node) {
        var owner = getCacheOwner(node);
        return owner.hasValue(CACHE) && owner.get(CACHE).containsKey(node.getId());
    }

    public static synchronized void setData(ClavaNode node, String data) {
        var owner = getCacheOwner(node);
        if (!owner.hasValue(CACHE)) {
            owner.set(CACHE, new HashMap<>());
        }
        owner.get(CACHE).put(node.getId(), data);

        Pragma pragma = getClavaData(node);
        if (pragma != null) {
            pragma.setContent(KEYWORD_DATA + " " + data);
        }
    }

    public static void clearData(ClavaNode node) {
        setData(node, "{}");
    }
    
    public static synchronized String getCacheData(ClavaNode node) {
        var owner = getCacheOwner(node);
        return owner.hasValue(CACHE) ? owner.get(CACHE).get(node.getId()) : null;
    }

    public static synchronized void clearAllCaches(List<ClavaNode> nodes) {
        for (var node : nodes) {
            var owner = getCacheOwner(node);
            if (owner.hasValue(CACHE)) {
                owner.get(CACHE).remove(node.getId());
            }
        }
    }

    public static synchronized void clearContextCache(ClavaContext context) {
        if (context.hasValue(CACHE)) {
            context.get(CACHE).clear();
        }
    }

    /**
     * 
     * 
     * @param node
     * @return if a pragma clava data exists that is associated with this node, returns it; otherwise returns null.
     */
    public static Pragma getClavaData(ClavaNode node) {

        for (var pragma : ClavaNodes.getPragmas(node)) {

            if (!pragma.getName().toLowerCase().equals("clava")) {
                continue;
            }

            // Parse content
            StringSplitter splitter = new StringSplitter(pragma.getContent());
            boolean isDataDirective = splitter.parseTry(StringSplitterRules::string)
                    .filter(string -> string.toLowerCase().equals(KEYWORD_DATA))
                    .isPresent();

            if (!isDataDirective) {
                continue;
            }

            return pragma;
        }

        return null;
    }

    /**
     * 
     * @param node
     * @return if node can accept a pragma, builds a new pragma clava data and inserts it before the node, returning the
     *         pragma. Otherwise, returns null
     */
    public static Pragma buildClavaData(ClavaNode node) {
        if (!ClavaNodes.acceptsPragmas(node)) {
            // Allow for data to be stored in cache but not be persistant in a pragma.
            // TODO: Revisit this behaviour. It can be misleading to allow for data to be stored as it implies that it
            // is being stored in a pragma.
            return null;
        }

        var pragma = node.getFactory().genericPragma(Arrays.asList("clava " + KEYWORD_DATA + " {}"));

        NodeInsertUtils.insertBefore(node, ClavaNodes.toStmt(pragma));

        return pragma;
    }

    public static String sanitizeJsonString(String json) {
        try {
            var gson = new Gson();
            var parsedJson = gson.fromJson(json, Object.class);
            return gson.toJson(parsedJson);
        } catch (Exception e) {
            throw new RuntimeException("Invalid JSON", e);
        }
    }

}

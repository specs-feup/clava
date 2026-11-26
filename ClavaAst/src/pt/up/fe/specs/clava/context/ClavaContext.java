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

package pt.up.fe.specs.clava.context;

import org.suikasoft.jOptions.DataStore.ADataClass;
import org.suikasoft.jOptions.Datakey.DataKey;
import org.suikasoft.jOptions.Datakey.KeyFactory;
import pt.up.fe.specs.clava.SourceLocation;
import pt.up.fe.specs.clava.ast.extra.App;
import pt.up.fe.specs.git.GitRepos;
import pt.up.fe.specs.util.SpecsCheck;
import pt.up.fe.specs.util.SpecsCollections;
import pt.up.fe.specs.util.utilities.CachedItems;
import pt.up.fe.specs.util.utilities.IdGenerator;

import java.io.File;
import java.util.*;

/**
 * State of one parse session: node ids, the node factory, the App history, ClavaData, and resources acquired while
 * weaving. The weaver creates a context per session and closes it when the session ends.
 */
public class ClavaContext extends ADataClass<ClavaContext> implements AutoCloseable {

    /// DATAKEYS BEGIN

    /**
     * The arguments used to call the parser.
     */
    public final static DataKey<Map<File, List<String>>> ARGUMENTS = KeyFactory
            .generic("arguments", (Map<File, List<String>>) new HashMap<File, List<String>>())
            .setCopyFunction(map -> new HashMap<>(map));

    /**
     * IDs generator
     */
    public final static DataKey<IdGenerator> ID_GENERATOR = KeyFactory
            .object("idGenerator", IdGenerator.class)
            .setDefault(() -> new IdGenerator())
            .setCopyFunction(id -> new IdGenerator(id));

    public final static DataKey<ClavaFactory> FACTORY = KeyFactory
            .object("factory", ClavaFactory.class);

    public final static DataKey<CachedItems<String, String>> CACHED_FILEPATHS = KeyFactory
            .generic("cachedFilepaths", () -> new CachedItems<String, String>(SourceLocation::canonicalPath, true));

    private final List<App> appStack;
    // ClavaData values by node id. Ids are only unique inside one context.
    private final Map<String, String> clavaData = Collections.synchronizedMap(new HashMap<>());
    private GitRepos gitRepos;
    private boolean closed;

    public ClavaContext() {
        // Set arguments
        set(ARGUMENTS, new HashMap<>());

        // Set IDs generator
        set(ID_GENERATOR, new IdGenerator());

        // Initialize factory
        set(FACTORY, new ClavaFactory(this));

        set(CACHED_FILEPATHS, new CachedItems<>(SourceLocation::canonicalPath, true));

        appStack = new ArrayList<>();
    }

    public ClavaContext addArguments(File sourceFile, List<String> arguments) {
        get(ARGUMENTS).put(sourceFile, arguments);
        return this;
    }

    public ClavaFactory getFactory() {
        return get(FACTORY);
    }

    /** ClavaData values of the nodes created in this context, keyed by node id. */
    public Map<String, String> getClavaData() {
        return clavaData;
    }

    /** Git clones private to this context, created on first use and deleted by {@link #close()}. */
    public synchronized GitRepos getGitRepos() {
        if (closed) {
            throw new IllegalStateException("Cannot acquire Git clones from a closed ClavaContext");
        }
        if (gitRepos == null) {
            gitRepos = GitRepos.newSession();
        }
        return gitRepos;
    }

    /**
     * Ends the session that owns this context: deletes its Git clones and its ClavaData. Nodes of this context stay
     * readable, without data.
     */
    @Override
    public synchronized void close() {
        closed = true;
        clavaData.clear();
        if (gitRepos != null) {
            gitRepos.close();
            gitRepos = null;
        }
    }

    public Optional<App> pushApp(App newApp) {
        // Verify if apps have the same context
        SpecsCheck.checkArgument(newApp.getContext() == this, () -> "Expected new App to have the same context");
        Optional<App> previousApp = SpecsCollections.lastTry(appStack);
        appStack.add(newApp);

        return previousApp;
    }

    /**
     * Only last element of the app list remains.
     */
    public void clearAppHistory() {
        if (appStack.size() < 2) {
            return;
        }

        var lastApp = SpecsCollections.last(appStack);
        appStack.clear();
        appStack.add(lastApp);
    }

    public App popApp() {
        App app = appStack.remove(appStack.size() - 1);

        return app;
    }

    public boolean isStackEmpty() {
        return appStack.isEmpty();
    }

    public int getStackSize() {
        return appStack.size();
    }

    public App getApp() {
        if (appStack.isEmpty()) {
            throw new RuntimeException("No App has been set yet");
        }

        return SpecsCollections.last(appStack);
    }

    /**
     * Returns the nth app from the top of the stack.<br>
     * <br>
     * E.g., if index is 1, returns the App immediately under the top of the stack.
     *
     * @param index
     * @return the nth app from the top of the stack, or empty if none exists
     */
    public Optional<App> getApp(int index) {
        if (index >= appStack.size()) {
            return Optional.empty();
        }

        return Optional.of(appStack.get(appStack.size() - index - 1));
    }
}

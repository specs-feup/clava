import Io from "@specs-feup/lara/api/lara/Io.js";
import Platforms from "@specs-feup/lara/api/lara/Platforms.js";
import CMaker from "@specs-feup/clava/api/clava/cmake/CMaker.js";

const cmaker = new CMaker("testapp")
  .addCxxFlags("-O3", "-std=c++11")
  .addLibs("stdc++")
  .addCurrentAst();

if (Platforms.isWindows()) {
  cmaker.setGenerator("MinGW Makefiles").setMakeCommand("mingw32-make");
} else {
  cmaker.setGenerator("Unix Makefiles").setCompiler("gcc");
}

// Build
const executable = cmaker.build();

if (executable !== undefined) {
  console.log("Created executable: " + Io.removeExtension(executable.getName()));
} else {
  console.log("Could not create executable");
}

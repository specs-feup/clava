import Clava from "@specs-feup/clava/api/clava/Clava.js";
import ClavaJoinPoints from "@specs-feup/clava/api/clava/ClavaJoinPoints.js";
import Io from "@specs-feup/lara/api/lara/Io.js";
import { fileURLToPath } from "url";

const headerFilePath = fileURLToPath(
    new URL("./cpp/src/add_header_file.h", import.meta.url)
);

const headerFile = Io.getPath(headerFilePath);

if (!Io.isFile(headerFile)) {
    throw new Error("Could not find header file " + headerFile);
}

// Manually add header file
const $file = ClavaJoinPoints.file(headerFile);
Clava.addFile($file);

console.log($file.code);

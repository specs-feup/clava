import fs from "node:fs";
import { registerSourceCode } from "@specs-feup/lara/vitest/weaverTestHelpers.ts";
import Query from "@specs-feup/lara/api/weaver/Query.ts";
import { FileJp, FunctionJp } from "../Joinpoints.ts";
import Clava from "./Clava.ts";
import ClavaJoinPoints from "./ClavaJoinPoints.ts";

describe("Clava", () => {
  registerSourceCode("int foo() { return 0; }\n");

  it("Keeps the folder of the current sources after failed rebuilds", () => {
    expect(Clava.rebuild()).toBe(true);
    const baseFolder = Clava.getBaseFolder();

    Query.search(FunctionJp).first()!.insertBefore("int broken = ;");
    for (let i = 0; i < 3; i++) {
      expect(() => Clava.rebuild()).toThrow("program.rebuild");
    }

    expect(Clava.getBaseFolder()).toBe(baseFolder);
    expect(fs.existsSync(baseFolder)).toBe(true);
  });

  it("Keeps the folder of the current sources after file rebuilds", () => {
    expect(Clava.rebuild()).toBe(true);
    const baseFolder = Clava.getBaseFolder();

    for (let i = 0; i < 3; i++) {
      Query.search(FileJp).first()!.rebuild();
    }

    expect(Clava.getBaseFolder()).toBe(baseFolder);
    expect(fs.existsSync(baseFolder)).toBe(true);
  });

  it("Keeps the relative folder of rebuilt files", () => {
    for (const folder of ["one", "two"]) {
      const $file = ClavaJoinPoints.file("same.cpp", folder);
      $file.insertBegin(`int ${folder}();`);
      Clava.addFile($file);
    }

    for (const $file of Query.search(FileJp, { name: "same.cpp" }).get()) {
      $file.rebuild();
    }

    const paths = Query.search(FileJp, { name: "same.cpp" })
      .get()
      .map(($file) => $file.relativeFilepath);
    expect(paths.sort()).toEqual(["one/same.cpp", "two/same.cpp"]);
  });
});

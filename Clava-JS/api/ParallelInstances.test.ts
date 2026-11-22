import { spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {
  registerJoinpointMapper,
  unwrapJoinPoint,
  wrapJoinPoint,
} from "@specs-feup/lara/api/LaraJoinPoint.ts";
import IdGenerator from "@specs-feup/lara/api/lara/util/IdGenerator.ts";
import Query from "@specs-feup/lara/api/weaver/Query.ts";
import Weaver from "@specs-feup/lara/api/weaver/Weaver.ts";
import JavaTypes from "@specs-feup/lara/api/lara/util/JavaTypes.ts";
import type { JavaClasses } from "@specs-feup/lara/api/lara/util/JavaTypes.ts";
import { FunctionJp } from "./Joinpoints.ts";
import ClavaJavaTypes from "./clava/ClavaJavaTypes.ts";

describe("parallel Clava instances", () => {
  it("keeps each static API call attached to its own WeaverEngine", async () => {
    class SessionFunctionJp extends FunctionJp {}

    async function runInstance(
      filename: string,
      functionName: string,
      wrapper: typeof FunctionJp,
    ): Promise<{ engineName: string; id: string; functionName: string }> {
      const context = await Weaver.createContext();
      const outputRoot = fs.mkdtempSync(
        path.join(os.tmpdir(), `clava-parallel-${functionName}-`),
      );

      try {
        return await Weaver.runWithContext(context, async () => {
          context.datastore.set(
            JavaTypes.LaraiKeys.OUTPUT_FOLDER,
            new JavaTypes.File(outputRoot),
          );
          context.datastore.set(
            ClavaJavaTypes.CxxWeaverOption.CHECK_SYNTAX,
            true,
          );
          context.datastore.set(
            ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION,
            true,
          );
          context.runSources(
            [filename],
            [`int ${functionName}() { return 0; }`],
          );
          expect(context.javaWeaver.rebuildAst(false)).toBe(true);

          const id = IdGenerator.next("parallel");

          const first = Query.search(FunctionJp, functionName).first();
          if (first === undefined) {
            throw new Error(`Could not find ${functionName}`);
          }

          first.data = { owner: functionName };
          const javaFunction = unwrapJoinPoint(first);
          registerJoinpointMapper({ function: wrapper });
          expect(wrapJoinPoint(javaFunction).constructor).toBe(wrapper);

          await new Promise<void>((resolve) => setImmediate(resolve));
          expect(wrapJoinPoint(javaFunction).constructor).toBe(wrapper);
          const second = Query.search(FunctionJp, functionName).first();
          const compatibilityGlobal = (
            globalThis as {
              __hidden?: { javaWeaver: JavaClasses.WeaverEngine };
            }
          ).__hidden;

          expect(second).toBeDefined();
          expect(first?.name).toBe(functionName);
          expect(second?.name).toBe(functionName);
          expect(second?.data).toEqual({ owner: functionName });
          expect(compatibilityGlobal?.javaWeaver).toBe(context.javaWeaver);

          return {
            engineName: Weaver.getWeaverEngine().getName(),
            functionName,
            id,
          };
        });
      } finally {
        try {
          context.shutdown();
        } finally {
          fs.rmSync(outputRoot, { recursive: true, force: true });
        }
      }
    }

    const names = await Promise.all([
      runInstance("parallel-a.cpp", "parallel_a", SessionFunctionJp),
      runInstance("parallel-b.cpp", "parallel_b", FunctionJp),
    ]);

    expect(names).toEqual([
      { engineName: "Clava", functionName: "parallel_a", id: "parallel0" },
      { engineName: "Clava", functionName: "parallel_b", id: "parallel0" },
    ]);
  });

  it("rejects a shared output folder across JVMs and allows it after shutdown", async () => {
    const context = await Weaver.createContext();
    const outputRoot = fs.mkdtempSync(path.join(os.tmpdir(), "clava-output-lock-"));
    const probe = () => spawnSync(process.execPath, [
      "--input-type=module", "--eval", `
        import { createWeaverContext } from "@specs-feup/lara/code/WeaverContext.ts";
        import JavaTypes from "@specs-feup/lara/api/lara/util/JavaTypes.ts";
        import ClavaJavaTypes from "./api/clava/ClavaJavaTypes.ts";
        import { weaverConfig } from "./code/WeaverConfiguration.ts";

        const context = await createWeaverContext(weaverConfig, { _: [], $0: "" });
        context.datastore.set(JavaTypes.LaraiKeys.OUTPUT_FOLDER, new JavaTypes.File(process.argv[1]));
        context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_WEAVING, true);
        context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION, true);
        try {
          context.start();
        } finally {
          context.shutdown();
        }
        process.exit(0);
      `, outputRoot,
    ], { encoding: "utf8", timeout: 20_000 });

    try {
      context.datastore.set(JavaTypes.LaraiKeys.OUTPUT_FOLDER, new JavaTypes.File(outputRoot));
      context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_WEAVING, true);
      context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION, true);
      context.start();

      const blocked = probe();
      expect(blocked.error).toBeUndefined();
      expect(blocked.status).not.toBe(0);
      expect(blocked.stderr).toContain("already owned by another active CxxWeaver");

      context.shutdown();
      const released = probe();
      expect(released.error).toBeUndefined();
      expect(released.status, released.stderr).toBe(0);
    } finally {
      try {
        context.shutdown();
      } finally {
        fs.rmSync(outputRoot, { recursive: true, force: true });
      }
    }
  });

  it("rejects a shared woven-output folder and releases it after shutdown", async () => {
    const first = await Weaver.createContext();
    const second = await Weaver.createContext();
    const outputRoot = fs.mkdtempSync(
      path.join(os.tmpdir(), "clava-shared-output-"),
    );

    const configure = (context: typeof first): void => {
      context.datastore.set(
        JavaTypes.LaraiKeys.OUTPUT_FOLDER,
        new JavaTypes.File(outputRoot),
      );
      context.datastore.set(
        ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION,
        true,
      );
    };

    try {
      configure(first);
      Weaver.runWithContext(first, () => {
        first.runSources(["shared-output-a.cpp"], ["int shared_a() { return 0; }"]);
      });

      configure(second);
      second.datastore.set(
        ClavaJavaTypes.CxxWeaverOption.DISABLE_CLAVA_INFO,
        false,
      );
      expect(() =>
        Weaver.runWithContext(second, () => {
          second.runSources(
            ["policy-conflict.cpp"],
            ["int policy_conflict() { return 0; }"]
          );
        }),
      ).toThrow("same DISABLE_CLAVA_INFO policy");

      second.datastore.set(
        ClavaJavaTypes.CxxWeaverOption.DISABLE_CLAVA_INFO,
        true,
      );
      expect(() =>
        Weaver.runWithContext(second, () => {
          second.runSources(
            ["shared-output-b.cpp"],
            ["int shared_b() { return 0; }"]
          );
        }),
      ).toThrow("already owned by another active CxxWeaver");

      first.shutdown();

      Weaver.runWithContext(second, () => {
        second.runSources(
          ["shared-output-b.cpp"],
          ["int shared_b() { return 0; }"]
        );
      });
    } finally {
      try {
        first.shutdown();
      } finally {
        try {
          second.shutdown();
        } finally {
          fs.rmSync(outputRoot, { recursive: true, force: true });
        }
      }
    }
  });
});

import { execFile } from "node:child_process";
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
import { withWeaverSession } from "@specs-feup/lara/vitest/weaverTestHelpers.ts";
import { FunctionJp } from "./Joinpoints.ts";
import ClavaJavaTypes from "./clava/ClavaJavaTypes.ts";

/** Runs Node without blocking the other tests of this worker. */
function runNode(args: string[]): Promise<{ failed: boolean; stderr: string }> {
  return new Promise((resolve) => {
    execFile(process.execPath, args, { timeout: 20_000 }, (error, _stdout, stderr) => {
      resolve({ failed: error !== null, stderr });
    });
  });
}

describe("parallel Clava instances", () => {
  it("keeps each static API call attached to its own WeaverEngine", async () => {
    class SessionFunctionJp extends FunctionJp {}

    async function runInstance(
      filename: string,
      functionName: string,
      wrapper: typeof FunctionJp,
    ): Promise<{ engineName: string; id: string; functionName: string }> {
      return withWeaverSession(async (context) => {
        context.datastore.set(ClavaJavaTypes.CxxWeaverOption.CHECK_SYNTAX, true);
        context.datastore.set(
          ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION,
          true,
        );
        await context.runSources([filename], [`int ${functionName}() { return 0; }`]);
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

        expect(second).toBeDefined();
        expect(first?.name).toBe(functionName);
        expect(second?.name).toBe(functionName);
        expect(second?.data).toEqual({ owner: functionName });
        expect(Weaver.getWeaverEngine()).toBe(context.javaWeaver);

        return {
          engineName: Weaver.getWeaverEngine().getName(),
          functionName,
          id,
        };
      });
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
    const probe = () => runNode([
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
          await context.start();
        } finally {
          await context.shutdown();
        }
        process.exit(0);
      `, outputRoot,
    ]);

    try {
      context.datastore.set(JavaTypes.LaraiKeys.OUTPUT_FOLDER, new JavaTypes.File(outputRoot));
      context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_WEAVING, true);
      context.datastore.set(ClavaJavaTypes.CxxWeaverOption.DISABLE_CODE_GENERATION, true);
      await context.start();

      const blocked = await probe();
      expect(blocked.failed).toBe(true);
      expect(blocked.stderr).toContain("already owned by another active CxxWeaver");

      await context.shutdown();
      const released = await probe();
      expect(released.failed, released.stderr).toBe(false);
    } finally {
      try {
        await context.shutdown();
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
      await first.runSources(["shared-output-a.cpp"], ["int shared_a() { return 0; }"]);

      configure(second);
      second.datastore.set(
        ClavaJavaTypes.CxxWeaverOption.DISABLE_CLAVA_INFO,
        false,
      );
      await expect(
        second.runSources(["policy-conflict.cpp"], ["int policy_conflict() { return 0; }"]),
      ).rejects.toThrow("same DISABLE_CLAVA_INFO policy");

      second.datastore.set(
        ClavaJavaTypes.CxxWeaverOption.DISABLE_CLAVA_INFO,
        true,
      );
      await expect(
        second.runSources(["shared-output-b.cpp"], ["int shared_b() { return 0; }"]),
      ).rejects.toThrow("already owned by another active CxxWeaver");

      await first.shutdown();

      await second.runSources(["shared-output-b.cpp"], ["int shared_b() { return 0; }"]);
    } finally {
      try {
        await first.shutdown();
      } finally {
        try {
          await second.shutdown();
        } finally {
          fs.rmSync(outputRoot, { recursive: true, force: true });
        }
      }
    }
  });
});

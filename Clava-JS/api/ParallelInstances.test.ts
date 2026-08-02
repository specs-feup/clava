import IdGenerator from "@specs-feup/lara/api/lara/util/IdGenerator.ts";
import Query from "@specs-feup/lara/api/weaver/Query.ts";
import Weaver from "@specs-feup/lara/api/weaver/Weaver.ts";
import { FunctionJp } from "./Joinpoints.ts";
import ClavaJavaTypes from "./clava/ClavaJavaTypes.ts";

describe("parallel Clava instances", () => {
  it("keeps each static API call attached to its own WeaverEngine", async () => {
    async function runInstance(
      filename: string,
      functionName: string,
    ): Promise<{ engineName: string; id: string; functionName: string }> {
      const context = await Weaver.createContext();

      try {
        return await Weaver.runWithContext(context, async () => {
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
          const id = IdGenerator.next("parallel");

          const first = Query.search(FunctionJp, functionName).first();
          await new Promise<void>((resolve) => setImmediate(resolve));
          const second = Query.search(FunctionJp, functionName).first();

          expect(first).toBeDefined();
          expect(second).toBeDefined();
          expect(first?.name).toBe(functionName);
          expect(second?.name).toBe(functionName);

          return {
            engineName: Weaver.getWeaverEngine().getName(),
            functionName,
            id,
          };
        });
      } finally {
        context.shutdown();
      }
    }

    const names = await Promise.all([
      runInstance("parallel-a.cpp", "parallel_a"),
      runInstance("parallel-b.cpp", "parallel_b"),
    ]);

    expect(names).toEqual([
      { engineName: "Clava", functionName: "parallel_a", id: "parallel0" },
      { engineName: "Clava", functionName: "parallel_b", id: "parallel0" },
    ]);
  });
});

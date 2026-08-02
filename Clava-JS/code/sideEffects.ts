import JavaTypes, {
  type JavaClasses,
} from "@specs-feup/lara/api/lara/util/JavaTypes.ts";

export function configureWeaver(javaWeaver: JavaClasses.WeaverEngine): void {
  const CxxWeaverOptions = JavaTypes.getType(
    "pt.up.fe.specs.clava.weaver.options.CxxWeaverOption",
  );
  javaWeaver.getData().get().set(CxxWeaverOptions.DISABLE_CLAVA_INFO, true);
}

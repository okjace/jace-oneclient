package kotlin.jvm.functions;

/** Compile-time stand-in (the real one comes from Fabric Language Kotlin). */
@FunctionalInterface
public interface Function0<R> {
	R invoke();
}

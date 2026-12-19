package kotlin.jvm.functions;

/** Compile-time stand-in for Kotlin's Function0 (the real one comes with Fabric Language Kotlin). */
public interface Function0<R> {
	R invoke();
}

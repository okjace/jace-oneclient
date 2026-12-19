package company.jace.social;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Function;

/**
 * Kotlin and kotlinx.coroutines from Java, by name: functions, Unit, Result, StateFlow and Job.
 * They come with Fabric Language Kotlin at run time; the mod is built without them.
 */
final class Kt {
	private Kt() {}

	static Class<?> type(String name) {
		try {
			return Class.forName(name, true, Kt.class.getClassLoader());
		} catch (ClassNotFoundException e) {
			throw new IllegalStateException(name + " is missing", e);
		}
	}

	private static final java.util.Map<String, Method> METHODS = new java.util.concurrent.ConcurrentHashMap<>();

	static Object call(Object target, String name, Object... args) {
		Class<?> owner = target instanceof Class<?> c ? c : target.getClass();
		Object receiver = target instanceof Class<?> ? null : target;
		String key = owner.getName() + "." + name + "/" + args.length;
		Method cached = METHODS.get(key);
		if (cached != null && fits(cached, args)) {
			return invoke(cached, receiver, args);
		}
		for (Method method : owner.getMethods()) {
			if (method.getName().equals(name) && method.getParameterCount() == args.length && fits(method, args)) {
				method.setAccessible(true);
				METHODS.put(key, method);
				return invoke(method, receiver, args);
			}
		}
		throw new IllegalStateException("no " + owner.getName() + "." + name + " for " + args.length + " arguments");
	}

	private static boolean fits(Method method, Object[] args) {
		Class<?>[] params = method.getParameterTypes();
		for (int i = 0; i < args.length; i++) {
			if (args[i] != null && !params[i].isPrimitive() && !params[i].isInstance(args[i])) {
				return false;
			}
		}
		return true;
	}

	static Object invoke(Method method, Object receiver, Object... args) {
		try {
			if (!method.canAccess(receiver)) {
				method.setAccessible(true);
			}
			return method.invoke(receiver, args);
		} catch (InvocationTargetException e) {
			Throwable cause = e.getCause();
			if (cause instanceof RuntimeException r) {
				throw r;
			}
			throw new IllegalStateException(cause);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A Kotlin object's INSTANCE. */
	static Object instance(String type) {
		try {
			return type(type).getField("INSTANCE").get(null);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static Object unit() {
		return instance("kotlin.Unit");
	}

	/** () -> Unit */
	static Object fn0(Runnable body) {
		return function("kotlin.jvm.functions.Function0", args -> {
			body.run();
			return unit();
		});
	}

	/** (x) -> Unit */
	static Object fn1(java.util.function.Consumer<Object> body) {
		return function("kotlin.jvm.functions.Function1", args -> {
			body.accept(args[0]);
			return unit();
		});
	}

	private static Object function(String type, Function<Object[], Object> body) {
		Class<?> iface = type(type);
		return Proxy.newProxyInstance(Kt.class.getClassLoader(), new Class<?>[] {iface}, (proxy, method, args) -> {
			switch (method.getName()) {
				case "invoke":
					return body.apply(args == null ? new Object[0] : args);
				case "equals":
					return proxy == args[0];
				case "hashCode":
					return System.identityHashCode(proxy);
				case "toString":
					return "Jace Social " + type;
				default:
					throw new UnsupportedOperationException(method.getName());
			}
		});
	}

	/** Kotlin's Result.success(value), boxed as functions receive it. */
	static Object success(Object value) {
		try {
			return type("kotlin.Result").getMethod("box-impl", Object.class).invoke(null, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Kotlin's Result.failure(error), boxed. */
	static Object failure(Throwable error) {
		try {
			Object inner = type("kotlin.ResultKt").getMethod("createFailure", Throwable.class).invoke(null, error);
			return type("kotlin.Result").getMethod("box-impl", Object.class).invoke(null, inner);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static Object mutableStateFlow(Object value) {
		try {
			return type("kotlinx.coroutines.flow.StateFlowKt").getMethod("MutableStateFlow", Object.class).invoke(null, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static Object value(Object flow) {
		return call(flow, "getValue");
	}

	static void setValue(Object flow, Object value) {
		call(flow, "setValue", value);
	}

	/** A Job that is already done, for Poly+ methods whose work happened here instead. */
	static Object doneJob() {
		try {
			Class<?> job = type("kotlinx.coroutines.Job");
			Object done = type("kotlinx.coroutines.JobKt").getMethod("Job", job).invoke(null, (Object) null);
			call(done, "complete");
			return done;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static Object enumValue(String type, String name) {
		try {
			return type(type).getField(name).get(null);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}

package net.lax1dude.eaglercraft.v1_8.teavmcompat.inject;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;

/**
 * Donor for java.lang.reflect.Method (see plugin.JdkMethodInjector).
 */
public final class MethodInject {

	public Annotation[][] getParameterAnnotations() {
		return new Annotation[0][];
	}

	public Class<?>[] getExceptionTypes() {
		return new Class<?>[0];
	}

	/** Placeholder: the target already has getReturnType(); never copied. */
	public Class<?> getReturnType() {
		return null;
	}

	/** Placeholder: the target already has getParameterTypes(); never copied. */
	public Class<?>[] getParameterTypes() {
		return null;
	}

	// VBV ViaVersion: Via's bundled SnakeYAML resolves generic property types when it
	// introspects a bean (never reached at runtime; the config is supplied in memory).
	public Type getGenericReturnType() {
		return getReturnType();
	}

	public Type[] getGenericParameterTypes() {
		return getParameterTypes();
	}

}

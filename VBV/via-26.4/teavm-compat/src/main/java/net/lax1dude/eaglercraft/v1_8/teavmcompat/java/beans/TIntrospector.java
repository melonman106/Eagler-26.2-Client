package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.beans;

/**
 * Link-only java.beans.Introspector stub. ViaVersion's AbstractViaConfig extends Via's YAML-based
 * Config class, whose bundled SnakeYAML references java.beans introspection; a client never lets
 * SnakeYAML introspect a bean (the config is supplied in memory).
 */
public class TIntrospector {
	private TIntrospector() {}

	public static TBeanInfo getBeanInfo(Class<?> beanClass) throws TIntrospectionException {
		throw new TIntrospectionException("java.beans.Introspector is not supported in the browser runtime");
	}

	public static TBeanInfo getBeanInfo(Class<?> beanClass, int flags) throws TIntrospectionException {
		throw new TIntrospectionException("java.beans.Introspector is not supported in the browser runtime");
	}
}

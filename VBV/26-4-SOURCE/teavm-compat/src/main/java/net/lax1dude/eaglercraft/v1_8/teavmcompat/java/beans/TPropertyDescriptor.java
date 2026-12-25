package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.beans;

import java.lang.reflect.Method;

/** Link-only java.beans.PropertyDescriptor stub (see TIntrospector). */
public class TPropertyDescriptor extends TFeatureDescriptor {
	private Class<?> propertyType;

	public TPropertyDescriptor(String propertyName, Class<?> beanClass) {
		setName(propertyName);
	}

	public Class<?> getPropertyType() {
		return propertyType;
	}

	public Method getReadMethod() {
		return null;
	}

	public Method getWriteMethod() {
		return null;
	}
}

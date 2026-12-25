package com.viaversion.viaversion.libs.fastutil.objects;

import java.io.Serializable;

/**
 * Link replacement for a nested class that ViaVersion's minimized bundled fastutil 8.5.x jar
 * stripped, although {@code ObjectSets.<clinit>} still calls {@code new UnmodifiableSet(...)}.
 * This file's top-level class has the binary name {@code ObjectSets$UnmodifiableSet}, so it
 * wins over the missing member class on the program classpath (same-FQN replacement, like
 * PipelineUtil and LongArrayType).
 */
public class ObjectSets$UnmodifiableSet<K> extends AbstractObjectSet<K> implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final ObjectSet<? extends K> s;

	public ObjectSets$UnmodifiableSet(ObjectSet<? extends K> s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
	}

	@Override
	public ObjectIterator<K> iterator() {
		return new ObjectIterator<K>() {
			private final java.util.Iterator<? extends K> i = s.iterator();

			@Override
			public boolean hasNext() {
				return i.hasNext();
			}

			@Override
			public K next() {
				return i.next();
			}

			@Override
			public void remove() {
				throw new UnsupportedOperationException();
			}
		};
	}

	@Override
	public int size() {
		return s.size();
	}

	@Override
	public boolean contains(Object o) {
		return s.contains(o);
	}

	@Override
	public boolean add(K k) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean remove(Object o) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void clear() {
		throw new UnsupportedOperationException();
	}

	@Override
	public Object[] toArray() {
		return s.toArray();
	}

	@Override
	public <T> T[] toArray(T[] a) {
		return s.toArray(a);
	}

	@Override
	public String toString() {
		return s.toString();
	}

	@Override
	public int hashCode() {
		return s.hashCode();
	}

	@Override
	@SuppressWarnings("unchecked")
	public boolean equals(Object o) {
		return o == this || s.equals(o);
	}

}

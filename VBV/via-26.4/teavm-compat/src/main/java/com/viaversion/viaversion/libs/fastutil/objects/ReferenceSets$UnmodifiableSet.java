package com.viaversion.viaversion.libs.fastutil.objects;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class ReferenceSets$UnmodifiableSet<K> extends AbstractReferenceSet<K> implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final ReferenceSet<? extends K> s;

	public ReferenceSets$UnmodifiableSet(ReferenceSet<? extends K> s) {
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
		return System.identityHashCode(this);
	}

	@Override
	public boolean equals(Object o) {
		return o == this || s.equals(o);
	}

}

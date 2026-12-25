package com.viaversion.viaversion.libs.fastutil.ints;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class IntSets$UnmodifiableSet extends AbstractIntSet implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final IntSet s;

	public IntSets$UnmodifiableSet(IntSet s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
	}

	@Override
	public IntIterator iterator() {
		return new IntIterator() {
			private final IntIterator i = s.iterator();

			@Override
			public boolean hasNext() {
				return i.hasNext();
			}

			@Override
			public int nextInt() {
				return i.nextInt();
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
	public boolean contains(int k) {
		return s.contains(k);
	}

	@Override
	public boolean add(int k) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean remove(int k) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void clear() {
		throw new UnsupportedOperationException();
	}

	@Override
	public int[] toIntArray() {
		return s.toIntArray();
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
	public boolean equals(Object o) {
		return o == this || s.equals(o);
	}

}

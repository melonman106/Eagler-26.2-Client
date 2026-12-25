package com.viaversion.viaversion.libs.fastutil.longs;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class LongSets$UnmodifiableSet extends AbstractLongSet implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final LongSet s;

	public LongSets$UnmodifiableSet(LongSet s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
	}

	@Override
	public LongIterator iterator() {
		return new LongIterator() {
			private final LongIterator i = s.iterator();

			@Override
			public boolean hasNext() {
				return i.hasNext();
			}

			@Override
			public long nextLong() {
				return i.nextLong();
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
	public boolean contains(long k) {
		return s.contains(k);
	}

	@Override
	public boolean add(long k) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean remove(long k) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void clear() {
		throw new UnsupportedOperationException();
	}

	@Override
	public long[] toLongArray() {
		return s.toLongArray();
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

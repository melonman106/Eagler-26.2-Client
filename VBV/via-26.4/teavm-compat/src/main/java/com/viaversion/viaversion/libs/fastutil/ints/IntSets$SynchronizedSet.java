package com.viaversion.viaversion.libs.fastutil.ints;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class IntSets$SynchronizedSet extends AbstractIntSet implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final IntSet s;
	protected final Object sync;

	public IntSets$SynchronizedSet(IntSet s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = s;
	}

	public IntSets$SynchronizedSet(IntSet s, Object sync) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = sync;
	}

	@Override
	public IntIterator iterator() {
		return new IntIterator() {
			private final IntIterator i = s.iterator();

			@Override
			public boolean hasNext() {
				synchronized (sync) {
					return i.hasNext();
				}
			}

			@Override
			public int nextInt() {
				synchronized (sync) {
					return i.nextInt();
				}
			}

			@Override
			public void remove() {
				synchronized (sync) {
					i.remove();
				}
			}
		};
	}

	@Override
	public int size() {
		synchronized (sync) {
			return s.size();
		}
	}

	@Override
	public boolean contains(int k) {
		synchronized (sync) {
			return s.contains(k);
		}
	}

	@Override
	public boolean add(int k) {
		synchronized (sync) {
			return s.add(k);
		}
	}

	@Override
	public boolean remove(int k) {
		synchronized (sync) {
			return s.remove(k);
		}
	}

	@Override
	public void clear() {
		synchronized (sync) {
			s.clear();
		}
	}

	@Override
	public int[] toIntArray() {
		synchronized (sync) {
			return s.toIntArray();
		}
	}

	@Override
	public String toString() {
		synchronized (sync) {
			return s.toString();
		}
	}

	@Override
	public int hashCode() {
		synchronized (sync) {
			return s.hashCode();
		}
	}

	@Override
	public boolean equals(Object o) {
		synchronized (sync) {
			return o == this || s.equals(o);
		}
	}

}

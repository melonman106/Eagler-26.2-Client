package com.viaversion.viaversion.libs.fastutil.longs;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class LongSets$SynchronizedSet extends AbstractLongSet implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final LongSet s;
	protected final Object sync;

	public LongSets$SynchronizedSet(LongSet s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = s;
	}

	public LongSets$SynchronizedSet(LongSet s, Object sync) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = sync;
	}

	@Override
	public LongIterator iterator() {
		return new LongIterator() {
			private final LongIterator i = s.iterator();

			@Override
			public boolean hasNext() {
				synchronized (sync) {
					return i.hasNext();
				}
			}

			@Override
			public long nextLong() {
				synchronized (sync) {
					return i.nextLong();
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
	public boolean contains(long k) {
		synchronized (sync) {
			return s.contains(k);
		}
	}

	@Override
	public boolean add(long k) {
		synchronized (sync) {
			return s.add(k);
		}
	}

	@Override
	public boolean remove(long k) {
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
	public long[] toLongArray() {
		synchronized (sync) {
			return s.toLongArray();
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

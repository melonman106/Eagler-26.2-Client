package com.viaversion.viaversion.libs.fastutil.objects;

import java.io.Serializable;

/**
 * Link replacement for a nested class stripped from ViaVersion's minimized bundled fastutil
 * (see {@code ObjectSets$UnmodifiableSet}).
 */
public class ReferenceSets$SynchronizedSet<K> extends AbstractReferenceSet<K> implements Serializable {

	private static final long serialVersionUID = 1L;
	protected final ReferenceSet<K> s;
	protected final Object sync;

	public ReferenceSets$SynchronizedSet(ReferenceSet<K> s) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = s;
	}

	public ReferenceSets$SynchronizedSet(ReferenceSet<K> s, Object sync) {
		if (s == null) {
			throw new NullPointerException();
		}
		this.s = s;
		this.sync = sync;
	}

	@Override
	public ObjectIterator<K> iterator() {
		return new ObjectIterator<K>() {
			private final java.util.Iterator<K> i = s.iterator();

			@Override
			public boolean hasNext() {
				synchronized (sync) {
					return i.hasNext();
				}
			}

			@Override
			public K next() {
				synchronized (sync) {
					return i.next();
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
	public boolean contains(Object o) {
		synchronized (sync) {
			return s.contains(o);
		}
	}

	@Override
	public boolean add(K k) {
		synchronized (sync) {
			return s.add(k);
		}
	}

	@Override
	public boolean remove(Object o) {
		synchronized (sync) {
			return s.remove(o);
		}
	}

	@Override
	public void clear() {
		synchronized (sync) {
			s.clear();
		}
	}

	@Override
	public Object[] toArray() {
		synchronized (sync) {
			return s.toArray();
		}
	}

	@Override
	public <T> T[] toArray(T[] a) {
		synchronized (sync) {
			return s.toArray(a);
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

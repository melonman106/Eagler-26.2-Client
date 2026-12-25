package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.util.concurrent;

import java.util.concurrent.Future;

/**
 * java.util.concurrent.ForkJoinTask for the single-threaded browser runtime: runs inline. ViaVersion's
 * bundled fastutil sorting helpers extend RecursiveAction and call getPool(); the inline pool never
 * runs them asynchronously, so results are not collected.
 */
public abstract class TForkJoinTask<V> implements Future<V>, Runnable {

	private boolean done;
	private Throwable failure;

	public final TForkJoinPool getPool() {
		return TForkJoinPool.commonPool();
	}

	public final TForkJoinTask<V> fork() {
		return this;
	}

	public final V join() {
		invoke();
		if (failure != null) {
			throw failure instanceof RuntimeException r ? r : new RuntimeException(failure);
		}
		return null;
	}

	public final V invoke() {
		if (!done) {
			try {
				exec();
			} catch (Throwable t) {
				failure = t;
			} finally {
				done = true;
			}
		}
		return null;
	}

	protected abstract boolean exec();

	@Override
	public void run() {
		invoke();
	}

	@Override
	public boolean cancel(boolean mayInterruptIfRunning) {
		return false;
	}

	@Override
	public boolean isCancelled() {
		return false;
	}

	@Override
	public boolean isDone() {
		return done;
	}

	@Override
	public V get() {
		return join();
	}

	@Override
	public V get(long timeout, java.util.concurrent.TimeUnit unit) {
		return join();
	}
}

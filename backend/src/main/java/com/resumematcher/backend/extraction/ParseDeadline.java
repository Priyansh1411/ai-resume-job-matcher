package com.resumematcher.backend.extraction;

/**
 * When a document's parsing must stop. The extractors check it at points they
 * pass through regularly (between pages and content-stream operators of a
 * PDF, between the chunks of a DOCX's parts), and also stop when their thread
 * is interrupted.
 *
 * <p>Cooperative only: code that never reaches one of those points can't be
 * stopped by it (see DocumentParsingGate for what bounds that).
 */
public final class ParseDeadline {

	private static final ParseDeadline NONE = new ParseDeadline(Long.MAX_VALUE, false);

	private final long deadlineNanos;
	private final boolean bounded;

	private ParseDeadline(long deadlineNanos, boolean bounded) {
		this.deadlineNanos = deadlineNanos;
		this.bounded = bounded;
	}

	public static ParseDeadline none() {
		return NONE;
	}

	public static ParseDeadline at(long deadlineNanos) {
		return new ParseDeadline(deadlineNanos, true);
	}

	/**
	 * @throws DocumentRejectedException once the deadline has passed or the
	 *         thread has been interrupted
	 */
	public void check() {
		if (Thread.currentThread().isInterrupted() || (bounded && System.nanoTime() - deadlineNanos > 0)) {
			throw new DocumentRejectedException("timeout", ExtractionLimits.TOO_SLOW);
		}
	}

}

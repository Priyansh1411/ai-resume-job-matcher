package com.resumematcher.backend.ai;

/**
 * Accounts for every request sent to a paid AI provider. A request may only
 * be dispatched after {@link #reserve} succeeds; the reservation covers its
 * worst case (input upper bound, the full output cap, and their cost) and is
 * settled afterwards with the provider-reported usage when there is one.
 */
public interface ProviderBudgetGuard {

	enum Kind {
		EMBEDDING, CHAT
	}

	/**
	 * @param kind                 which endpoint
	 * @param model                the configured model id
	 * @param baseUrl              the configured provider base URL
	 * @param inputTokenUpperBound see {@link TokenEstimates}
	 * @param maxOutputTokens      the output cap sent with the request (0 for embeddings)
	 */
	record Call(Kind kind, String model, String baseUrl, long inputTokenUpperBound, long maxOutputTokens) {
	}

	interface Reservation {

		/** The provider reported usage: record it (the attempt stays counted). */
		void settle(long inputTokens, long outputTokens);

		/** No trustworthy usage (failure, timeout, unparseable reply): keep the worst case. */
		void settleUnknown();
	}

	/**
	 * Reserves the worst case for one attempt, or throws
	 * {@link BudgetExceededException} without reserving anything if it would
	 * exceed any limit, or if accounting can't be done reliably.
	 */
	Reservation reserve(Call call);

	/** True when this guard enforces limits (live evaluation); false when it only lets calls through. */
	boolean enforcing();

	/** Guard used when no budget is configured: ordinary deployments and offline tests. */
	ProviderBudgetGuard UNLIMITED = new ProviderBudgetGuard() {

		private static final Reservation NO_OP = new Reservation() {
			@Override
			public void settle(long inputTokens, long outputTokens) {
			}

			@Override
			public void settleUnknown() {
			}
		};

		@Override
		public Reservation reserve(Call call) {
			return NO_OP;
		}

		@Override
		public boolean enforcing() {
			return false;
		}
	};

}

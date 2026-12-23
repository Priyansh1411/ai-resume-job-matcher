package com.resumematcher.backend.ai;

/**
 * A provider request was refused before dispatch: it would exceed a budget
 * limit, or accounting could not be done reliably. Nothing was sent.
 */
public class BudgetExceededException extends RuntimeException {

	public BudgetExceededException(String message) {
		super(message);
	}

	public BudgetExceededException(String message, Throwable cause) {
		super(message, cause);
	}

}

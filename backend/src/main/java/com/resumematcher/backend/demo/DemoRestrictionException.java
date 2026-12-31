package com.resumematcher.backend.demo;

/** A request the public demo doesn't allow (403, its message shown to the user). */
public class DemoRestrictionException extends RuntimeException {

	public DemoRestrictionException(String message) {
		super(message, null, false, false);
	}

}

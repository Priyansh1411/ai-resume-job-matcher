package com.resumematcher.backend.demo;

/** No such sample, or the public demo is off (404). */
public class SampleNotFoundException extends RuntimeException {

	public SampleNotFoundException() {
		super("Not found", null, false, false);
	}

}

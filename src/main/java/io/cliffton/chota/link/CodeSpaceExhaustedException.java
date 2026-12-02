package io.cliffton.chota.link;

/** No free short code could be allocated within the retry budget. */
public class CodeSpaceExhaustedException extends RuntimeException {

	public CodeSpaceExhaustedException(int attempts) {
		super("Could not allocate a unique code after " + attempts + " attempts");
	}
}

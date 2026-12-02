package io.cliffton.chota.link;

/** The requested lifetime is outside the allowed range of days. */
public class InvalidTtlException extends RuntimeException {

	public InvalidTtlException(int maxTtlDays) {
		super("ttlDays must be between 1 and " + maxTtlDays);
	}
}

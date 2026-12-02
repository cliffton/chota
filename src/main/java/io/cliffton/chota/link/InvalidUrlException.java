package io.cliffton.chota.link;

public class InvalidUrlException extends RuntimeException {

	public InvalidUrlException(String reason) {
		super(reason);
	}
}

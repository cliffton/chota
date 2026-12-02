package io.cliffton.chota.link;

/** The code is unknown or the link has expired. */
public class LinkNotFoundException extends RuntimeException {

	public LinkNotFoundException(String code) {
		super("No active link for code " + code);
	}
}

package io.cliffton.chota.link;

import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

/** Generates random, non-enumerable base62 short codes. */
@Component
public class CodeGenerator {

	/** Length of every short code. The route regex and the {@code char(7)} column depend on it. */
	public static final int CODE_LENGTH = 7;

	static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

	private final RandomGenerator random;

	public CodeGenerator(RandomGenerator random) {
		this.random = random;
	}

	public String next() {
		StringBuilder sb = new StringBuilder(CODE_LENGTH);
		for (int i = 0; i < CODE_LENGTH; i++) {
			sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return sb.toString();
	}

	public static boolean isWellFormed(String code) {
		if (code == null || code.length() != CODE_LENGTH) {
			return false;
		}
		return code.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0);
	}
}

package io.cliffton.chota.link;

import io.cliffton.chota.config.ChotaProperties;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

/** Generates random, non-enumerable base62 short codes. */
@Component
public class CodeGenerator {

	static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

	private final int length;
	private final RandomGenerator random;

	public CodeGenerator(ChotaProperties props, RandomGenerator random) {
		this.length = props.codeLength();
		this.random = random;
	}

	public String next() {
		StringBuilder sb = new StringBuilder(length);
		for (int i = 0; i < length; i++) {
			sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return sb.toString();
	}

	public static boolean isWellFormed(String code, int length) {
		if (code == null || code.length() != length) {
			return false;
		}
		return code.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0);
	}
}

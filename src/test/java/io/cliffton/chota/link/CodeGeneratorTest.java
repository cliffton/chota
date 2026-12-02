package io.cliffton.chota.link;

import static org.assertj.core.api.Assertions.assertThat;

import io.cliffton.chota.config.ChotaProperties;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

	private static ChotaProperties props() {
		return new ChotaProperties(URI.create("http://localhost:8080"), 7, Duration.ofHours(1), 365, 5);
	}

	@Test
	void codesHaveConfiguredLengthAndAlphabet() {
		CodeGenerator generator = new CodeGenerator(props(), new Random(1));
		for (int i = 0; i < 10_000; i++) {
			String code = generator.next();
			assertThat(code).hasSize(7);
			assertThat(code.chars().allMatch(c -> CodeGenerator.ALPHABET.indexOf(c) >= 0)).isTrue();
		}
	}

	@Test
	void isDeterministicForSeededRandom() {
		CodeGenerator a = new CodeGenerator(props(), new Random(42));
		CodeGenerator b = new CodeGenerator(props(), new Random(42));
		List<String> first = new ArrayList<>();
		List<String> second = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			first.add(a.next());
			second.add(b.next());
		}
		assertThat(first).isEqualTo(second);
	}

	@Test
	void isWellFormed() {
		assertThat(CodeGenerator.isWellFormed("aB3xY9z", 7)).isTrue();
		assertThat(CodeGenerator.isWellFormed("abc", 7)).isFalse();
		assertThat(CodeGenerator.isWellFormed("abcdefgh", 7)).isFalse();
		assertThat(CodeGenerator.isWellFormed("abc-def", 7)).isFalse();
		assertThat(CodeGenerator.isWellFormed("favicon.ico", 7)).isFalse();
		assertThat(CodeGenerator.isWellFormed(null, 7)).isFalse();
	}
}

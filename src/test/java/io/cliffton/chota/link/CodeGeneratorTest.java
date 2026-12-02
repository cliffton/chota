package io.cliffton.chota.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

	@Test
	void codesHaveFixedLengthAndAlphabet() {
		CodeGenerator generator = new CodeGenerator(new Random(1));
		for (int i = 0; i < 10_000; i++) {
			String code = generator.next();
			assertThat(code).hasSize(CodeGenerator.CODE_LENGTH);
			assertThat(code.chars().allMatch(c -> CodeGenerator.ALPHABET.indexOf(c) >= 0)).isTrue();
		}
	}

	@Test
	void isDeterministicForSeededRandom() {
		CodeGenerator a = new CodeGenerator(new Random(42));
		CodeGenerator b = new CodeGenerator(new Random(42));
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
		assertThat(CodeGenerator.isWellFormed("aB3xY9z")).isTrue();
		assertThat(CodeGenerator.isWellFormed("abc")).isFalse();
		assertThat(CodeGenerator.isWellFormed("abcdefgh")).isFalse();
		assertThat(CodeGenerator.isWellFormed("abc-def")).isFalse();
		assertThat(CodeGenerator.isWellFormed("favicon.ico")).isFalse();
		assertThat(CodeGenerator.isWellFormed(null)).isFalse();
	}
}

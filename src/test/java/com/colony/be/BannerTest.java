package com.colony.be;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ResourceBanner;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class BannerTest {

	private final MockEnvironment environment = new MockEnvironment()
		.withProperty("java.version", System.getProperty("java.version"));

	@AfterEach
	void resetAnsi() {
		AnsiOutput.setEnabled(AnsiOutput.Enabled.DETECT);
	}

	@Test
	void isPlainAsciiWithEveryPlaceholderResolvedWhenColourIsOff() {
		AnsiOutput.setEnabled(AnsiOutput.Enabled.NEVER);
		environment.setProperty("spring.profiles.active", "staging");

		String banner = render();

		assertThat(banner).contains("colony-be", "Spring Boot", "Java", "profiles: staging")
			.doesNotContain("${", "\u001B");
		assertThat(StandardCharsets.US_ASCII.newEncoder().canEncode(banner)).isTrue();
		assertThat(banner.lines()).allMatch(line -> line.length() <= 80);
	}

	@Test
	void usesColourWhenSupported() {
		AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);

		assertThat(render()).contains("\u001B[38;5;173m", "profiles: default");
	}

	@Test
	void isOffInProd() throws Exception {
		var prod = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"));

		assertThat(prod).singleElement()
			.satisfies(source -> assertThat(source.getProperty("spring.main.banner-mode")).hasToString("off"));
	}

	private String render() {
		var out = new ByteArrayOutputStream();
		new ResourceBanner(new ClassPathResource("banner.txt")).printBanner(environment, ColonyBeApplication.class,
				new PrintStream(out, true, StandardCharsets.UTF_8));
		return out.toString(StandardCharsets.UTF_8);
	}

}

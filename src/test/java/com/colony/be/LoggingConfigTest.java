package com.colony.be;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogFile;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.logback.LogbackLoggingSystem;
import org.springframework.mock.env.MockEnvironment;

/** logback-spring.xml: console only outside prod, files only in prod. */
class LoggingConfigTest {

	final LogbackLoggingSystem logging = new LogbackLoggingSystem(getClass().getClassLoader());

	Logger root(MockEnvironment env) {
		logging.cleanUp(); // drop Boot's "already initialised" marker left by earlier Spring contexts in this JVM
		logging.beforeInitialize();
		logging.initialize(new LoggingInitializationContext(env), "classpath:logback-spring.xml", LogFile.get(env)); // as Boot does: exports LOG_PATH
		return ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Logger.ROOT_LOGGER_NAME);
	}

	@AfterEach
	void restoreDefault() {
		root(new MockEnvironment()); // later tests in this JVM keep console logging
	}

	@Test
	void prodLogsToFilesOnly(@TempDir Path dir) {
		var env = new MockEnvironment().withProperty("logging.file.path", dir.toString());
		env.setActiveProfiles("prod");
		Logger root = root(env);

		assertNotNull(root.getAppender("FILE"));
		assertNotNull(root.getAppender("ERROR_FILE"));
		assertNull(root.getAppender("CONSOLE"));
		assertTrue(Files.exists(dir.resolve("colony-be.log")));
		assertTrue(Files.exists(dir.resolve("colony-be-error.log")));
	}

	@Test
	void devLogsToConsoleOnly() {
		var env = new MockEnvironment();
		env.setActiveProfiles("dev");
		Logger root = root(env);

		assertNotNull(root.getAppender("CONSOLE"));
		assertNull(root.getAppender("FILE"));
		assertNull(root.getAppender("ERROR_FILE"));
	}

	@Test
	void defaultProfileLogsToConsoleOnly() {
		Logger root = root(new MockEnvironment());

		assertNotNull(root.getAppender("CONSOLE"));
		assertNull(root.getAppender("FILE"));
	}
}

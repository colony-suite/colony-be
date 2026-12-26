package com.colony.be.shared.mail;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class MailServiceTest {

	JavaMailSender sender = mock(JavaMailSender.class);
	MailService service = new MailService(sender, "noreply@colony.com");

	@Test
	void sendsPlainTextFromConfiguredAddress() {
		service.send("ada@example.com", "Subject", "Body");
		var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(sender, timeout(2000)).send(captor.capture()); // sent on a virtual thread
		var m = captor.getValue();
		assertEquals("noreply@colony.com", m.getFrom());
		assertArrayEquals(new String[] {"ada@example.com"}, m.getTo());
		assertEquals("Subject", m.getSubject());
		assertEquals("Body", m.getText());
	}

	@Test
	void smtpFailureNeverReachesTheCaller() {
		doThrow(new MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
		service.send("ada@example.com", "Subject", "Body"); // no exception
		verify(sender, timeout(2000)).send(any(SimpleMailMessage.class));
	}

	@Test
	void failureLogKeepsRequestIdAndLeavesOutTheAddress() throws InterruptedException {
		var appender = new ListAppender<ILoggingEvent>();
		appender.start();
		var logger = (Logger) LoggerFactory.getLogger(MailService.class);
		logger.addAppender(appender);
		doThrow(new MailSendException("550 5.1.1 <ada@example.com> User unknown")).when(sender).send(any(SimpleMailMessage.class));
		try {
			MDC.put("requestId", "mail-1");
			service.send("ada@example.com", "Subject", "Body");
			MDC.clear();
			for (int i = 0; i < 200 && appender.list.isEmpty(); i++) {
				Thread.sleep(10); // logged on the mail thread
			}

			var event = appender.list.getFirst();
			assertEquals("mail-1", event.getMDCPropertyMap().get("requestId"));
			assertTrue(event.getFormattedMessage().contains("MailSendException"));
			assertFalse(event.getFormattedMessage().contains("ada@example.com"));
		} finally {
			logger.detachAppender(appender);
		}
	}
}

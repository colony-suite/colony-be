package com.colony.be.shared.mail;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
}

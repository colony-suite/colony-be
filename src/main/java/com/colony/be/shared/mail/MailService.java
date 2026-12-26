package com.colony.be.shared.mail;

import com.colony.be.shared.logging.MdcTaskDecorator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Plain-text mail from {@code colony.mail.from} over the {@code spring.mail.*} SMTP server (Mailpit in dev).
 * Sends on a virtual thread so callers never wait on SMTP: response times don't depend on whether a mail went out,
 * and an SMTP outage can't fail the request.
 * ponytail: fire-and-forget, no retry or outbox; add a queue if delivery must be guaranteed.
 */
@Slf4j
@Service
public class MailService {

	private final JavaMailSender sender;
	private final String from;

	MailService(JavaMailSender sender, @Value("${colony.mail.from}") String from) {
		this.sender = sender;
		this.from = from;
	}

	public void send(String to, String subject, String text) {
		var message = new SimpleMailMessage();
		message.setFrom(from);
		message.setTo(to);
		message.setSubject(subject);
		message.setText(text);
		Thread.ofVirtual().start(MdcTaskDecorator.wrap(() -> {
			try {
				sender.send(message);
				log.debug("Sent mail \"{}\"", subject); // never the recipient or body (may hold a link)
			} catch (MailException e) {
				// only the subject and the exception type: the body may hold a link, the SMTP reply may quote the address
				log.error("Could not send mail \"{}\": {}", subject, e.getClass().getSimpleName());
			}
		}));
	}
}

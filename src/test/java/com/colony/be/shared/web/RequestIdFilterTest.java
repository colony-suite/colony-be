package com.colony.be.shared.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.ServletException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

	final RequestIdFilter filter = new RequestIdFilter();

	/** Runs the filter and returns the request id the chain saw in the MDC. */
	String run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
		AtomicReference<String> seen = new AtomicReference<>();
		filter.doFilter(request, response, (req, res) -> seen.set(MDC.get(RequestIdFilter.MDC_KEY)));
		return seen.get();
	}

	@Test
	void generatesIdWhenHeaderMissing() throws Exception {
		var response = new MockHttpServletResponse();
		String id = run(new MockHttpServletRequest(), response);

		UUID.fromString(id);
		assertEquals(id, response.getHeader(RequestIdFilter.HEADER));
		assertNull(MDC.get(RequestIdFilter.MDC_KEY));
	}

	@Test
	void keepsValidIncomingId() throws Exception {
		var request = new MockHttpServletRequest();
		request.addHeader(RequestIdFilter.HEADER, "abc-123");
		var response = new MockHttpServletResponse();

		assertEquals("abc-123", run(request, response));
		assertEquals("abc-123", response.getHeader(RequestIdFilter.HEADER));
	}

	@Test
	void replacesUnsafeIncomingId() throws Exception {
		for (String bad : new String[] {"a".repeat(65), "abc\nINFO fake line", "has space", ""}) {
			var request = new MockHttpServletRequest();
			request.addHeader(RequestIdFilter.HEADER, bad);
			var response = new MockHttpServletResponse();

			String id = run(request, response);
			assertNotEquals(bad, id);
			UUID.fromString(id);
			assertEquals(id, response.getHeader(RequestIdFilter.HEADER));
		}
	}

	@Test
	void clearsMdcWhenChainThrows() {
		assertThrows(ServletException.class, () -> filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
				(req, res) -> { throw new ServletException("boom"); }));
		assertNull(MDC.get(RequestIdFilter.MDC_KEY));
	}

	@Test
	void logsUnhandledExceptionWithRequestId() {
		var appender = new ListAppender<ILoggingEvent>();
		appender.start();
		var logger = (Logger) LoggerFactory.getLogger(RequestIdFilter.class);
		logger.addAppender(appender);
		try {
			var request = new MockHttpServletRequest("GET", "/api/boom");
			request.addHeader(RequestIdFilter.HEADER, "boom-1");
			assertThrows(IllegalStateException.class, () -> filter.doFilter(request, new MockHttpServletResponse(),
					(req, res) -> { throw new IllegalStateException("boom"); }));

			var event = appender.list.getFirst();
			assertEquals(Level.ERROR, event.getLevel());
			assertEquals("boom-1", event.getMDCPropertyMap().get(RequestIdFilter.MDC_KEY));
			assertEquals("Unhandled exception on GET /api/boom", event.getFormattedMessage());
		} finally {
			logger.detachAppender(appender);
		}
	}
}

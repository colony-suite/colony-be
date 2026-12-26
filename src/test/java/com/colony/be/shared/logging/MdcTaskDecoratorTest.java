package com.colony.be.shared.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class MdcTaskDecoratorTest {

	@AfterEach
	void clear() {
		MDC.clear();
	}

	void runOnOtherThread(Runnable task) throws InterruptedException {
		Thread.ofVirtual().start(task).join();
	}

	@Test
	void wrapCarriesCallersMdcToAnotherThread() throws Exception {
		MDC.put("requestId", "r-1");
		var seen = new AtomicReference<String>();
		var task = MdcTaskDecorator.wrap(() -> seen.set(MDC.get("requestId")));
		MDC.clear(); // captured at wrap time, not run time

		runOnOtherThread(task);
		assertEquals("r-1", seen.get());
	}

	@Test
	void decorateDoesTheSame() throws Exception {
		MDC.put("requestId", "r-2");
		var seen = new AtomicReference<String>();
		runOnOtherThread(new MdcTaskDecorator().decorate(() -> seen.set(MDC.get("requestId"))));
		assertEquals("r-2", seen.get());
	}

	@Test
	void restoresTheRunningThreadsOwnMdc() {
		MDC.put("requestId", "caller");
		var task = MdcTaskDecorator.wrap(() -> assertEquals("caller", MDC.get("requestId")));
		MDC.put("requestId", "pooled-thread");

		task.run(); // same thread stands in for a pooled worker with its own MDC
		assertEquals("pooled-thread", MDC.get("requestId"));
	}

	@Test
	void noCallerMdcRunsWithEmptyMdc() {
		var task = MdcTaskDecorator.wrap(() -> assertNull(MDC.get("requestId")));
		MDC.put("requestId", "leftover");

		task.run();
		assertEquals("leftover", MDC.get("requestId"));
	}
}

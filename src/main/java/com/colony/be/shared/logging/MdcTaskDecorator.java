package com.colony.be.shared.logging;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

/**
 * Carries the MDC (the request id) to work that runs on another thread. Boot applies this bean to its task executor,
 * so {@code @Async} and {@code @ApplicationModuleListener} get it for free; wrap raw threads with {@link #wrap}.
 */
@Component
public class MdcTaskDecorator implements TaskDecorator {

	@Override
	public Runnable decorate(Runnable task) {
		return wrap(task);
	}

	/** The task with the caller's MDC; the running thread's own MDC is restored afterwards. */
	public static Runnable wrap(Runnable task) {
		Map<String, String> context = MDC.getCopyOfContextMap();
		return () -> {
			Map<String, String> previous = MDC.getCopyOfContextMap();
			set(context);
			try {
				task.run();
			} finally {
				set(previous);
			}
		};
	}

	private static void set(Map<String, String> context) {
		if (context == null) {
			MDC.clear();
		} else {
			MDC.setContextMap(context);
		}
	}
}

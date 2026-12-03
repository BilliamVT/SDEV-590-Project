package com.housework.api.schedule;

/**
 * The job can't be started (409, BILLIAMVT-78): someone else already started it, or the day is done
 * or skipped, or its task was deleted.
 */
public class NotStartableException extends RuntimeException {

	public NotStartableException(String message) {
		super(message);
	}

}

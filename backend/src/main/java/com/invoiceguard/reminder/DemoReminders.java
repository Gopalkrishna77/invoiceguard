package com.invoiceguard.reminder;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.invoiceguard.identity.CurrentMember;

/** Turns on the suggested reminder schedule in a demo sandbox, sending manually after review. */
@Component
public class DemoReminders {

	private final ReminderService reminders;

	DemoReminders(ReminderService reminders) {
		this.reminders = reminders;
	}

	public void useSuggestedSchedule(CurrentMember member) {
		reminders.saveSettings(member, false, ReminderService.SUGGESTED_SCHEDULE.stream()
			.map(day -> new ReminderService.Rule(day, true))
			.toList());
	}

	/** Builds today's queue now rather than waiting for the hourly job. */
	public void prepare(UUID organizationId) {
		reminders.runFor(organizationId);
	}
}

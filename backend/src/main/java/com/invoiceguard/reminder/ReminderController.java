package com.invoiceguard.reminder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.mail.MailDispatcher;
import com.invoiceguard.shared.ApiException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
class ReminderController {

	private static final Logger log = LoggerFactory.getLogger(ReminderController.class);
	/** Signatures older than this are refused, so a captured request can't be replayed later. */
	private static final long MAX_SKEW_SECONDS = 300;

	record RuleBody(@NotNull @Min(value = -30, message = "Use -30 to 90 days.") @Max(value = 90, message = "Use -30 to 90 days.") Integer offsetDays,
			boolean enabled) {
	}

	record SettingsBody(boolean autoSend, @NotNull @Size(max = 10, message = "Use at most 10 reminder days.") List<@Valid RuleBody> rules) {
	}

	record SkipBody(@Size(max = 200) String note) {
	}

	private final ReminderService reminders;
	private final MailDispatcher dispatcher;
	private final String jobSecret;

	ReminderController(ReminderService reminders, MailDispatcher dispatcher,
			@Value("${app.jobs.secret:}") String jobSecret) {
		this.reminders = reminders;
		this.dispatcher = dispatcher;
		this.jobSecret = jobSecret;
	}

	@GetMapping("/api/v1/reminder-settings")
	ReminderService.Settings settings(CurrentMember member) {
		return reminders.settings(member);
	}

	@PutMapping("/api/v1/reminder-settings")
	ReminderService.Settings save(CurrentMember member, @Valid @RequestBody SettingsBody body) {
		return reminders.saveSettings(member, body.autoSend(),
				body.rules().stream().map(r -> new ReminderService.Rule(r.offsetDays(), r.enabled())).toList());
	}

	@GetMapping("/api/v1/work-queue")
	ReminderService.WorkQueue workQueue(CurrentMember member) {
		return reminders.workQueue(member);
	}

	@PostMapping("/api/v1/reminders/{id}/send")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void send(CurrentMember member, @PathVariable UUID id) {
		reminders.send(member, id);
	}

	@PostMapping("/api/v1/reminders/{id}/skip")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void skip(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody(required = false) SkipBody body) {
		reminders.skip(member, id, body == null ? null : body.note());
	}

	/**
	 * Runs the daily work on request from a scheduler (for example GitHub Actions), which also
	 * wakes a sleeping free server. The caller signs "daily.{unix seconds}" with the shared
	 * secret using HMAC-SHA256. Without a configured secret the endpoint does not exist.
	 */
	@PostMapping("/api/v1/internal/jobs/daily")
	Map<String, Integer> runDaily(@RequestHeader(name = "X-Job-Timestamp", required = false) String timestamp,
			@RequestHeader(name = "X-Job-Signature", required = false) String signature) {
		if (jobSecret.isBlank()) {
			throw ApiException.notFound("Page");
		}
		verify(timestamp, signature);
		int created = reminders.runDaily();
		int emails = dispatcher.dispatchDue();
		return Map.of("remindersCreated", created, "emailsAttempted", emails);
	}

	/** The same work, hourly, whenever the server happens to be awake. It is safe to repeat. */
	@Scheduled(cron = "${app.jobs.cron:0 5 * * * *}")
	void hourly() {
		int created = reminders.runDaily();
		if (created > 0) {
			log.info("Created {} reminders", created);
		}
	}

	private void verify(String timestamp, String signature) {
		ApiException refused = ApiException.unauthorized("bad_signature", "The job request is not signed correctly.");
		if (timestamp == null || signature == null) {
			throw refused;
		}
		long seconds;
		try {
			seconds = Long.parseLong(timestamp);
		}
		catch (NumberFormatException ex) {
			throw refused;
		}
		if (Math.abs(Instant.now().getEpochSecond() - seconds) > MAX_SKEW_SECONDS) {
			throw refused;
		}
		byte[] expected = sign(jobSecret, "daily." + seconds);
		byte[] given;
		try {
			given = HexFormat.of().parseHex(signature);
		}
		catch (IllegalArgumentException ex) {
			throw refused;
		}
		// Constant-time comparison, so timing reveals nothing about the right signature.
		if (!MessageDigest.isEqual(expected, given)) {
			throw refused;
		}
	}

	static byte[] sign(String secret, String message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}
}

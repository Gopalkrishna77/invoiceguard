package com.invoiceguard.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class OrganizationSettingsTest extends IntegrationTest {

	static final String PROFILE = """
			{"name": "Acme Studio", "legalName": "Acme Studio Private Limited", "email": "billing@acme.test",
			 "phone": "+91 40 1234 5678", "taxNumber": "36AAACA1234A1Z5", "addressLine1": "12 Road No. 3",
			 "city": "Hyderabad", "region": "Telangana", "postalCode": "500034", "countryCode": "IN",
			 "defaultCurrency": "INR", "timeZone": "Asia/Kolkata", "paymentTermsDays": 15}
			""";

	Cookie owner;

	@BeforeEach
	void createOrganisation() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
	}

	@Test
	void newOrganisationsStartWithSensibleDefaults() throws Exception {
		getAs(owner, "/api/v1/organization").andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.name").value("Acme"))
			.andExpect(jsonPath("$.profile.defaultCurrency").value("INR"))
			.andExpect(jsonPath("$.profile.timeZone").value("Asia/Kolkata"))
			.andExpect(jsonPath("$.profile.paymentTermsDays").value(30))
			.andExpect(jsonPath("$.hasLogo").value(false));
	}

	@Test
	void financeAdminsCanUpdateTheProfileAndTheChangeIsAudited() throws Exception {
		Cookie finance = addMember(owner, "Fi Nance", "fi@example.test", "FINANCE_ADMIN");
		putAs(finance, "/api/v1/organization", PROFILE).andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.legalName").value("Acme Studio Private Limited"))
			.andExpect(jsonPath("$.profile.paymentTermsDays").value(15));

		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("organization.updated"))
			.andExpect(jsonPath("$.items[0].details.fields").value(org.hamcrest.Matchers.hasItems("name", "legalName",
					"paymentTermsDays")));
		// Saving again with no change records nothing new.
		long before = jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single();
		putAs(finance, "/api/v1/organization", PROFILE).andExpect(status().isOk());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single()).isEqualTo(before);
	}

	@Test
	void otherRolesCanReadButNotChangeIt() throws Exception {
		Cookie specialist = addMember(owner, "Ar Spec", "ar@example.test", "AR_SPECIALIST");
		getAs(specialist, "/api/v1/organization").andExpect(status().isOk());
		putAs(specialist, "/api/v1/organization", PROFILE).andExpect(status().isForbidden());
	}

	@Test
	void unknownCountriesCurrenciesAndTimeZonesAreRejected() throws Exception {
		putAs(owner, "/api/v1/organization", """
				{"name": "Acme", "countryCode": "XX", "defaultCurrency": "ABC", "timeZone": "Mars/Base",
				 "paymentTermsDays": 400}
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[?(@.field == 'countryCode')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'defaultCurrency')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'timeZone')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'paymentTermsDays')]").exists());
	}

	@Test
	void referenceListsMatchWhatTheServerAccepts() throws Exception {
		getAs(owner, "/api/v1/reference").andExpect(status().isOk())
			.andExpect(jsonPath("$.countries[?(@.code == 'IN')].name").value("India"))
			.andExpect(jsonPath("$.currencies[?(@.code == 'INR')]").exists())
			.andExpect(jsonPath("$.timeZones[?(@ == 'Asia/Kolkata')]").exists());
	}

	@Test
	void aLogoIsCheckedShrunkAndStoredAsPng() throws Exception {
		uploadLogo(owner, image(1600, 400, "jpeg"), "logo.jpg").andExpect(status().isNoContent());

		byte[] stored = getAs(owner, "/api/v1/organization/logo").andExpect(status().isOk())
			.andExpect(content().contentType(MediaType.IMAGE_PNG))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		BufferedImage result = ImageIO.read(new ByteArrayInputStream(stored));
		assertThat(result.getWidth()).isEqualTo(800);
		assertThat(result.getHeight()).isEqualTo(200);
		getAs(owner, "/api/v1/organization").andExpect(jsonPath("$.hasLogo").value(true));

		deleteAs(owner, "/api/v1/organization/logo").andExpect(status().isNoContent());
		getAs(owner, "/api/v1/organization/logo").andExpect(status().isNotFound());
	}

	@Test
	void filesThatAreNotSafeImagesAreRefused() throws Exception {
		uploadLogo(owner, "<svg onload=alert(1)>".getBytes(), "logo.png").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("invalid_image"));
		uploadLogo(owner, image(5000, 10, "png"), "wide.png").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("invalid_image"));
		uploadLogo(owner, new byte[290 * 1024], "huge.png").andExpect(status().isPayloadTooLarge());
	}

	@Test
	void onlySettingsRolesChangeTheLogoAndEachOrganisationSeesOnlyItsOwn() throws Exception {
		Cookie accountant = addMember(owner, "Ac Count", "ac@example.test", "ACCOUNTANT");
		uploadLogo(accountant, image(100, 100, "png"), "logo.png").andExpect(status().isForbidden());

		uploadLogo(owner, image(100, 100, "png"), "logo.png").andExpect(status().isNoContent());
		getAs(accountant, "/api/v1/organization/logo").andExpect(status().isOk());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/organization/logo").andExpect(status().isNotFound());
	}

	private ResultActions uploadLogo(Cookie session, byte[] bytes, String name) throws Exception {
		return mvc.perform(multipart(HttpMethod.PUT, "/api/v1/organization/logo")
			.file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
			.with(csrf())
			.cookie(session));
	}

	private static byte[] image(int width, int height, String format) throws Exception {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, format, out);
		return out.toByteArray();
	}
}

package se.skvf.kaninregister.addo;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static se.skvf.kaninregister.addo.OfflineSigning.OFFLINE_URL;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import net.addosign.api.v1.RecipientsApi;
import net.addosign.api.v1.SigningFilesApi;
import net.addosign.api.v1.SigningsApi;
import net.addosign.api.v1.UploadsApi;
import se.skvf.kaninregister.BunnyTest;

public class AddoSigningServiceOfflineTest extends BunnyTest {
	
	private static final Optional<Boolean> SIGNING_ONGOING = Optional.empty();
	private static final Optional<Boolean> SIGNING_SUCCESSFUL = Optional.of(true);
	private static final Optional<Boolean> SIGNING_FAILED = Optional.of(false);

	@InjectMocks
	private AddoSigningService service;

	@Mock
	private UploadsApi uploadApi;
	@Mock
	private SigningsApi signingApi;
	@Mock
	private RecipientsApi recipientApi;
	@Mock
	private SigningFilesApi filesApi;

	@BeforeEach
	public void setup() {
		service.setApprovalUrl("pdf");
	}
	
	@Test
	public void startSigning() throws Exception {
		
		Signing signing = service.startSigning();
		assertThat(signing.getId())
			.isNotNull();
		assertThat(signing.getTransactionUrl())
			.startsWith(OFFLINE_URL)
			.endsWith(String.valueOf(signing.getId()));
	}
	
	@Test
	public void noSigning() throws Exception {
		
		service.setApprovalUrl("");
		
		Signing signing = service.startSigning();
		assertThat(signing.getId())
			.isEqualTo(-1);
		assertThat(signing.getTransactionUrl())
			.isNull();
	}
	
	@ParameterizedTest
	@MethodSource("signingStatusScenarios")
	public void checkSigning(Boolean state, Optional<Boolean> expectedStatus) throws Exception {
		
		int id = service.startSigning().getId();
		
		if (state != null) {
			service.setSigningState(id, null, state);
		}
		
		assertThat(service.checkSigning(id)).isEqualTo(expectedStatus);
	}
	
	public static Stream<Arguments> signingStatusScenarios() {
		return Stream.of(
					Arguments.of(null, SIGNING_ONGOING),
					Arguments.of(TRUE, SIGNING_SUCCESSFUL),
					Arguments.of(FALSE, SIGNING_FAILED)
				);
	}

	@Test
	public void getSignature() throws Exception {
		
		int id = service.startSigning().getId();
		String subject = randomUUID().toString();
		
		service.setSigningState(id, subject, true);
		
		assertThat(service.getSignature(id))
			.extracting("subject", "signature")
			.containsExactly(subject, String.valueOf(id));
		
		assertThat(service.getSignature(id)).isNull();
	}
}

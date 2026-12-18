package se.skvf.kaninregister.addo;

import static java.io.File.createTempFile;
import static java.util.UUID.randomUUID;
import static org.apache.commons.io.FileUtils.writeByteArrayToFile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static se.skvf.kaninregister.addo.AddoSigningService.SIGNING_COMMENT;
import static se.skvf.kaninregister.addo.AddoSigningService.SIGNING_NAME;
import static se.skvf.kaninregister.addo.SigningMethod.SWEDISH_BANKID;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.Optional;
import java.util.stream.Stream;

import javax.ws.rs.WebApplicationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import net.addosign.api.v1.CreateSigningRequest;
import net.addosign.api.v1.CreateSigningResponse;
import net.addosign.api.v1.RecipientDetailsResponse;
import net.addosign.api.v1.RecipientStateEnum;
import net.addosign.api.v1.RecipientsApi;
import net.addosign.api.v1.RequestSigningMethodEnum;
import net.addosign.api.v1.SigningFilesApi;
import net.addosign.api.v1.SigningsApi;
import net.addosign.api.v1.UploadFileResponse;
import net.addosign.api.v1.UploadsApi;
import se.skvf.kaninregister.BunnyTest;

public class AddoSigningServiceTest extends BunnyTest {
	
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
	
	@Captor
	private ArgumentCaptor<CreateSigningRequest> signingRequest;
	
	private String approvalUrl;
	private String url;
	private String token;
	private int group;
	private String storageId;
	
	@BeforeEach
	public void setup() {
		url = randomUUID().toString();
		service.setUrl(url);
		token = randomUUID().toString();
		service.setToken(token);
		approvalUrl = randomUUID().toString();
		service.setApprovalUrl(approvalUrl);
		group = (int) randomUUID().getLeastSignificantBits();
		service.setGroup(group);
		
		storageId = randomUUID().toString();
		UploadFileResponse storage = new UploadFileResponse();
		storage.setStorageId(storageId);
		when(uploadApi.uploadFile(any())).thenReturn(storage);
	}
	
	@Test
	public void startSigning_signingError() throws Exception {
		
		service.setTestUrl(url(new byte[0]));
		
		WebApplicationException error = new WebApplicationException(randomUUID().toString());
		when(signingApi.createSigning(eq(group), signingRequest.capture())).thenThrow(error);
		
		WebApplicationException exception = assertThrows(WebApplicationException.class, () -> service.startSigning());
		assertThat(exception).isSameAs(error);
	}
	
	private static URL url(byte[] content) throws IOException {
		File file = createTempFile("addo", "pdf");
		file.deleteOnExit();
		writeByteArrayToFile(file, content);
		return file.toURI().toURL();
	}
	
	@Test
	public void startSigning_apiError() throws Exception {
		
		service.setTestUrl(url(new byte[0]));
		
		NullPointerException error = new NullPointerException();
		when(signingApi.createSigning(eq(group), signingRequest.capture())).thenThrow(error);
			
		IOException exception = assertThrows(IOException.class, () -> service.startSigning());
		assertThat(exception.getCause()).isSameAs(error);
	}
	
	@Test
	public void startSigning() throws Exception {
		
		String data = randomUUID().toString();
		service.setTestUrl(url(data.getBytes()));
		
		CreateSigningResponse signingResponse = new CreateSigningResponse();
		signingResponse.setId((int)randomUUID().getLeastSignificantBits());
		
		when(signingApi.createSigning(eq(group), signingRequest.capture())).thenReturn(signingResponse);
		
		RecipientDetailsResponse recipientResponse = new RecipientDetailsResponse();
		recipientResponse.setUrl(randomUUID().toString());
		when(recipientApi.getRecipient(signingResponse.getId(), 0)).thenReturn(recipientResponse);

		Signing signing = service.startSigning();
		assertThat(signing.getId())
			.isEqualTo(signingResponse.getId());
		assertThat(signing.getTransactionUrl())
			.isEqualTo(recipientResponse.getUrl());

		CreateSigningRequest request = signingRequest.getValue();

		assertThat(request.getNotificationIntervalDays())
			.isEqualTo(100);
		assertThat(request.getLastReminderDays())
			.isEqualTo(0);
			
		assertThat(request.getName())
			.isEqualTo(SIGNING_NAME);
		assertThat(request.getStartsAt())
			.isNull();
			
		assertThat(request.getSenderDetails())
			.usingRecursiveComparison()
			.isEqualTo(AddoSigningService.createSender());
		assertThat(request.getFiles())
			.hasSize(1)
			.allSatisfy(f -> {
				assertThat(f.getStorageId()).isEqualTo(storageId);
			});
		assertThat(request.getFileGroups())
			.hasSize(1)
			.allSatisfy(fg -> {
				assertThat(fg.getId()).isEqualTo(0);
			});
		assertThat(request.getRecipientGroups())
			.hasSize(1)
			.allSatisfy(rg -> {
				assertThat(rg.getId()).isEqualTo(0);
			});
		assertThat(request.getStages())
			.hasSize(1)
			.allSatisfy(s -> {
				assertThat(s.getSenderComment()).isEqualTo(SIGNING_COMMENT);
			});
			
		assertThat(request.getRecipients())
			.hasSize(1)
			.allSatisfy(r -> {
				assertThat(r.getDistributionMethods()).isEmpty();
				assertThat(r.getSendWelcomeNotification()).isFalse();
				assertThat(r.getNotificationMethods()).isEmpty();
				assertThat(r.getSigningMethod()).isEqualTo(RequestSigningMethodEnum.NUMBER_5); // BankID
			});
	}
	
	@Test
	public void checkSigning_statusError() throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		WebApplicationException error = new WebApplicationException();
		when(recipientApi.getRecipient(id, 0)).thenThrow(error);
			
		WebApplicationException exception = assertThrows(WebApplicationException.class, () -> service.checkSigning(id));
		assertThat(exception).isSameAs(error);
	}
	
	@Test
	public void checkSigning_apiError() throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		NullPointerException error = new NullPointerException();
		when(recipientApi.getRecipient(id, 0)).thenThrow(error);
			
		IOException exception = assertThrows(IOException.class, () -> service.checkSigning(id));
		assertThat(exception.getCause()).isSameAs(error);
	}
	
	@ParameterizedTest
	@MethodSource("signingStatusScenarios")
	public void checkSigning(RecipientStateEnum state, Optional<Boolean> expectedStatus) throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		RecipientDetailsResponse statusResponse = new RecipientDetailsResponse();
		statusResponse.setState(state);
		
		when(recipientApi.getRecipient(id, 0)).thenReturn(statusResponse);
			
		assertThat(service.checkSigning(id)).isEqualTo(expectedStatus);
	}
	
	public static Stream<Arguments> signingStatusScenarios() {
		return Stream.of(
					Arguments.of(RecipientStateEnum.NUMBER_2, SIGNING_ONGOING), // Pending
					Arguments.of(RecipientStateEnum.NUMBER_6, SIGNING_SUCCESSFUL), // Completed
					Arguments.of(RecipientStateEnum.NUMBER_1, SIGNING_ONGOING), // Created
					Arguments.of(RecipientStateEnum.NUMBER_7, SIGNING_FAILED), // Expired
					Arguments.of(RecipientStateEnum.NUMBER_MINUS_1, SIGNING_FAILED), // Failed
					Arguments.of(RecipientStateEnum.NUMBER_10, SIGNING_FAILED), // Rejected
					Arguments.of(RecipientStateEnum.NUMBER_3, SIGNING_ONGOING), // Started
					Arguments.of(RecipientStateEnum.NUMBER_8, SIGNING_FAILED) // Cancelled
				);
	}

	@Test
	public void getSignature_getError() throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		WebApplicationException error = new WebApplicationException();
		doThrow(error).when(filesApi).downloadSigningFile(id, 0);

		assertThat(service.getSignature(id))
			.extracting("subject", "signature")
			.containsExactly("" + id, "javax.ws.rs.WebApplicationException (HTTP 500 Internal Server Error)");
	}
	
	@Test
	public void getSignature_apiError() throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		NullPointerException error = new NullPointerException();
		doThrow(error).when(filesApi).downloadSigningFile(id, 0);
			
		assertThat(service.getSignature(id))
			.extracting("subject", "signature")
			.containsExactly("" + id, "java.lang.NullPointerException (null)");
	}

	@Test
	public void getSignature_unknown() throws Exception {
		
		int id = (int) randomUUID().getLeastSignificantBits();
		
		doNothing().when(filesApi).downloadSigningFile(id, 0);
			
		assertThat(service.getSignature(id))
			.extracting("subject", "signature")
			.containsExactly("" + id, "java.io.IOException (Error: End-of-File, expected line at offset 0)");
	}
}

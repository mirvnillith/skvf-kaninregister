package se.skvf.kaninregister.addo;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;
import static com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES;
import static java.util.Arrays.asList;
import static java.util.Optional.ofNullable;
import static javax.ws.rs.core.Response.Status.PAYMENT_REQUIRED;
import static net.addosign.api.v1.RequestSigningMethodEnum.NUMBER_5;
import static org.apache.commons.codec.binary.Base64.encodeBase64String;
import static org.apache.commons.codec.digest.DigestUtils.digest;
import static org.apache.commons.codec.digest.DigestUtils.getSha512Digest;
import static org.apache.commons.io.IOUtils.copy;
import static org.apache.commons.lang3.StringUtils.isAnyEmpty;
import static org.apache.commons.lang3.StringUtils.isEmpty;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.util.Base64.Encoder;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import javax.annotation.PostConstruct;
import javax.ws.rs.BadRequestException;
import javax.ws.rs.WebApplicationException;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.cxf.ext.logging.LoggingInInterceptor;
import org.apache.cxf.ext.logging.LoggingOutInterceptor;
import org.apache.cxf.helpers.IOUtils;
import org.apache.cxf.jaxrs.client.ClientConfiguration;
import org.apache.cxf.jaxrs.client.JAXRSClientFactory;
import org.apache.cxf.jaxrs.client.WebClient;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.fdf.FDFDocument;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.glassfish.jersey.jackson.internal.jackson.jaxrs.json.JacksonJaxbJsonProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.addosign.api.v1.CreateFileGroupRequest;
import net.addosign.api.v1.CreateFileRequest;
import net.addosign.api.v1.CreateRecipientGroupRequest;
import net.addosign.api.v1.CreateRecipientRequest;
import net.addosign.api.v1.CreateSenderDetailsRequest;
import net.addosign.api.v1.CreateSigningRequest;
import net.addosign.api.v1.CreateSigningResponse;
import net.addosign.api.v1.CreateStageFileGroupRequest;
import net.addosign.api.v1.CreateStageRequest;
import net.addosign.api.v1.RecipientDetailsResponse;
import net.addosign.api.v1.RecipientStateEnum;
import net.addosign.api.v1.RecipientsApi;
import net.addosign.api.v1.SigningFilesApi;
import net.addosign.api.v1.SigningsApi;
import net.addosign.api.v1.UploadFileResponse;
import net.addosign.api.v1.UploadsApi;

@Component
public class AddoSigningService {

	static final String ONE_DAY = "P1D";
	static final String SIGNING_NAME = "Samtyckesavtal för SKVFs kaninregister";
	static final String SIGNING_COMMENT = "Detta dokument beskriver hur vi hanterar din information i vårt register";

	private static final Log LOG = LogFactory.getLog(AddoSigningService.class);
	private static final String NOT_ENOUGH_CREDITS = "\"FaultCode\":304";
	
	private UploadsApi uploadApi;
	private SigningsApi signingApi;
	private RecipientsApi recipientApi;
	private SigningFilesApi filesApi;
	
	@Value("${skvf.addo.url:}")
	private String url;
	@Value("${skvf.addo.group:}")
	private int group;
	@Value("${skvf.addo.token:}")
	private String token;
	@Value("${skvf.addo.template:}")
	private int templateId;
	@Value("${skvf.approval.url:}")
	private String approvalUrl;
	private URL testUrl;
	@Value("${skvf.dev.addo:false}")
	private boolean test;
	@Value("${skvf.dev.log:false}")
	private boolean log;
	
	private Map<Integer, OfflineSigning> offlineSignings = new HashMap<>();
	
	void setUrl(String url) {
		this.url = url;
	}
	
	void setGroup(int group) {
		this.group = group;
	}
	
	void setToken(String token) {
		this.token = token;
	}
	
	void setApprovalUrl(String approvalUrl) {
		this.approvalUrl = approvalUrl;
	}
	
	void setTestUrl(URL testUrl) {
		this.testUrl = testUrl;
	}
	
	private boolean isOffline() {
		return isAnyEmpty(url, token);
	}
	
	@PostConstruct
	public void setup() throws Exception {
		
		ObjectMapper mapper = new ObjectMapper();
        mapper.setSerializationInclusion(NON_NULL);
        mapper.configure(FAIL_ON_UNKNOWN_PROPERTIES, false);
		JacksonJaxbJsonProvider jsonProvider = new JacksonJaxbJsonProvider();
		jsonProvider.setMapper(mapper);
		
		uploadApi = createClient(UploadsApi.class, jsonProvider);
		signingApi = createClient(SigningsApi.class, jsonProvider);
		recipientApi = createClient(RecipientsApi.class, jsonProvider);
		filesApi = createClient(SigningFilesApi.class, jsonProvider);
		
		if (test) {
			new AddoRuntimeTest().test(this);
		}
	}

	private <T> T createClient(Class<T> api, JacksonJaxbJsonProvider jsonProvider) {
		T client = JAXRSClientFactory.create(url, api, asList(jsonProvider));
		WebClient.client(client).header("Authorization", "Bearer " + token);
		if (log) {
			addLogging(client);
		}
		return client;
	}

	private static void addLogging(Object api) {
		ClientConfiguration config = WebClient.getConfig(api);
		config.getInInterceptors().add(new LoggingInInterceptor());
		config.getOutInterceptors().add(new LoggingOutInterceptor());
	}
	
	public synchronized void clearSigning(int id) {
		offlineSignings.remove(id);
	}
	
	public synchronized Signing startSigning() throws IOException {
		
		if (isEmpty(approvalUrl)) {
			return new NoSigning();
		}
		
		if (isOffline()) {
			OfflineSigning signing = new OfflineSigning(approvalUrl);
			offlineSignings.put(signing.getId(), signing);
			return signing;
		}
		
		CreateSigningRequest signingRequest = new CreateSigningRequest();
		signingRequest.setName(SIGNING_NAME);
		signingRequest.setNotificationIntervalDays(100);
		signingRequest.setLastReminderDays(0);
		signingRequest.setSenderDetails(createSender());
		CreateRecipientRequest recipient = createRecipient();
		signingRequest.addRecipientsItem(recipient);
		signingRequest.addRecipientGroupsItem(new CreateRecipientGroupRequest(recipient.getName()));
		signingRequest.addFilesItem(createFile(testUrl == null ? new URL(approvalUrl) : testUrl));
		signingRequest.addFileGroupsItem(new CreateFileGroupRequest(SIGNING_NAME));
		signingRequest.addStagesItem(new CreateStageRequest()
				.senderComment(SIGNING_COMMENT)
				.addFileGroupsItem(new CreateStageFileGroupRequest().fileGroupId(0).addRecipientGroupIdsItem(0)));
		
		LOG.info("createSigning()");
		Integer id;
		try {
			CreateSigningResponse signing = apiCall(() -> signingApi.createSigning(group, signingRequest));
			id = signing.getId();
			LOG.info("createSigning(" + id + "): " + signing.getToken());
		} catch (BadRequestException badRequest) {
			String payload = badRequest.getResponse().readEntity(String.class);
			if (payload.contains(NOT_ENOUGH_CREDITS)) {
				throw new WebApplicationException(PAYMENT_REQUIRED);
			}
			throw badRequest;
		}
			
		RecipientDetailsResponse details = getSigningDetails(id);
			
		return new Signing(details.getUrl(), id);
	}

	private CreateFileRequest createFile(URL pdf) throws IOException {
		
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		copy(pdf.openStream(), bytes);
		UploadFileResponse upload = apiCall(() -> uploadApi.uploadFile(new ByteArrayInputStream(bytes.toByteArray())));
		return new CreateFileRequest(upload.getStorageId());
	}

	private RecipientDetailsResponse getSigningDetails(int id) throws IOException {
		LOG.info("getSigningDetails(" + id + ")");
		RecipientDetailsResponse details = apiCall(() -> recipientApi.getRecipient(id, 0));
		LOG.info("getSigningDetails(" + id + "): " + details.getState());
		return details;
	}
	
	private static final Set<String> SUCCESSFUL_SIGNING = Set.of(
			RecipientStateEnum.NUMBER_6.name() // Completed 
		);
	private static final Set<String> FAILED_SIGNING = Set.of(
			RecipientStateEnum.NUMBER_MINUS_1.name(), // Failed 
			RecipientStateEnum.NUMBER_10.name(), // Rejected 
			RecipientStateEnum.NUMBER_8.name(), // Cancelled 
			RecipientStateEnum.NUMBER_7.name() // Expired 
			);
	
	/**
	 * Checks signing status.
	 * @param id
	 * @return true if signing successful, false if signing failed and empty if signing ongoing
	 */
	public synchronized Optional<Boolean> checkSigning(int id) throws IOException {
		
		if (isOffline()) {
			return ofNullable(offlineSignings.get(id)).map(OfflineSigning::getState);
		}
		
		String state = getSigningDetails( id).getState().name();
		if (SUCCESSFUL_SIGNING.contains(state)) {
			return Optional.of(true);
		} else if (FAILED_SIGNING.contains(state)) {
			return Optional.of(false);
		} else {
			return Optional.empty();
		}
	}

	public synchronized void setSigningState(int id, String subject, boolean success) {
		ofNullable(offlineSignings.get(id))
			.ifPresent(os -> os.setState(subject, success));
	}
	
	public synchronized Signature getSignature(int id) throws IOException {
		
		if (isOffline()) {
			OfflineSigning signing = offlineSignings.get(id);
			if (signing == null) {
				return null;
			}
			offlineSignings.remove(id);
			return signing.getSignature();
		}
		
		try {
			LOG.info("downloadSigningFile(" + id + ",0)");
			filesApi.downloadSigningFile(id, 0);
			java.io.InputStream get = new ByteArrayInputStream(new byte[0]);
			byte[] bytes = IOUtils.readBytesFromStream(get);
			LOG.info("downloadSigningFile(" + id + ",0): " + bytes.length + " bytes");
		
			try (PDDocument pdf = org.apache.pdfbox.Loader.loadPDF(bytes)) {
				PDSignature signature = pdf.getSignatureDictionaries().getFirst();
				return new Signature(approvalUrl, signature.getName(), encodeBase64String(signature.getContents(bytes)));
			}
		} catch (Exception e) {
			LOG.error("Failed to download signature for " + id, e);
			Throwable cause = e.getCause() == null
					? e
					: e.getCause();
			return new Signature(approvalUrl, String.valueOf(id), cause.getClass().getName() + " (" + cause.getMessage() + ")");
		}
	}
	
	private static CreateRecipientRequest createRecipient() {
		CreateRecipientRequest recipient = new CreateRecipientRequest();
		recipient.setSendWelcomeNotification(false);
		recipient.setSigningMethod(NUMBER_5); // BankID
		recipient.setName("Kaninägare");
		recipient.setEmail("kaninregistret@skvf.se");
		return recipient;
	}

	static CreateSenderDetailsRequest createSender() {
		CreateSenderDetailsRequest sender = new CreateSenderDetailsRequest();
		sender.setName("Kaninregistret");
		sender.setCompanyName("Sveriges Kaninvälfärdsförening");
		sender.setEmail("kaninregistret@skvf.se");
		return sender;
	}

	static String sha64(String string) {
		return encodeBase64String(digest(getSha512Digest(), string.getBytes()));
	}
	
	private static <T> T apiCall(Supplier<T> call) throws IOException {
		try {
			return call.get();
		} catch (WebApplicationException e) {
			LOG.error("Addo error", e);
			throw e;
		} catch (Exception e) {
			LOG.error("Unexpected error", e);
			throw new IOException("Addo error", e);
		}
	}
}

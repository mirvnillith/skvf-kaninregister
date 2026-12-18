package se.skvf.kaninregister.addo;

import static java.util.UUID.randomUUID;

public class OfflineSigning extends Signing {

	static final String OFFLINE_URL="/signOffline/";
	
	private Boolean state;
	private String subject;
	
	public OfflineSigning(String url) {
		super(url, (int)randomUUID().getLeastSignificantBits());
	}
	
	@Override
	public String getTransactionUrl() {
		return OFFLINE_URL + getId();
	}
	
	public void setState(String subject, boolean state) {
		this.state = state;
		this.subject = subject;
	}
	
	public Boolean getState() {
		return state;
	}

	public Signature getSignature() {
		return new Signature(url, subject, String.valueOf(id));
	}
}

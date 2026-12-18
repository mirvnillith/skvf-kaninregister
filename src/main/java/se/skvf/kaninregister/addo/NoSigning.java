package se.skvf.kaninregister.addo;

public class NoSigning extends Signing {

	public NoSigning() {
		super(null, -1);
	}

	@Override
	public String getTransactionUrl() {
		return null;
	}
}

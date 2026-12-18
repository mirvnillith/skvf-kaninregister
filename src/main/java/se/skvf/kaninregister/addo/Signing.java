package se.skvf.kaninregister.addo;

public class Signing {

	protected final String url;
	protected final int id;
	
	public Signing(String url, int id) {
		this.url = url;
		this.id = id;
	}
	
	public int getId() {
		return id;
	}
	
	public String getTransactionUrl() {
		return url;
	}
}

package org.deri.grefine.rdf.vocab;

import java.io.InputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.Rio;

import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.QueryLanguage;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.eclipse.rdf4j.repository.RepositoryException;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.sail.inferencer.fc.ForwardChainingRDFSInferencer;
import org.eclipse.rdf4j.sail.memory.MemoryStore;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;

public class VocabularyImporter {
	
	private static final Map<String, String> FETCH_OVERRIDES = Map.of(
    	"http://schema.org/", "https://schema.org/version/latest/schemaorg-current-http.ttl",
    	"https://schema.org/", "https://schema.org/version/latest/schemaorg-current-https.ttl"
	);

	public void importVocabulary(String name, String uri, String fetchUrl,
        List<RDFSClass> classes, List<RDFSProperty> properties) throws VocabularyImportException {
        String effectiveFetch = FETCH_OVERRIDES.getOrDefault(uri, fetchUrl);
		Repository repository = getModel(effectiveFetch);
	    try {
	        getTerms(repository, name, uri, classes, properties);
	    } finally {
	        repository.shutDown();
	    }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(java.time.Duration.ofSeconds(15))
        .build();

    private static final String ACCEPT =
    "text/turtle, application/rdf+xml;q=0.9, application/ld+json;q=0.8, "
    + "application/n-triples;q=0.7, */*;q=0.1";

	private static final int MAX_REDIRECTS = 15;

	private HttpResponse<InputStream> fetch(String url, String accept)
	        throws IOException, InterruptedException, VocabularyImportException {
	    URI current = URI.create(url);
	    for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
	        HttpRequest req = HttpRequest.newBuilder(current)
	                .header("Accept", accept)
	                .header("User-Agent", "open-refine-rdf-extension")
	                .timeout(java.time.Duration.ofSeconds(60))
	                .GET().build();
	        HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
	        int sc = resp.statusCode();
	        if (sc == 301 || sc == 302 || sc == 303 || sc == 307 || sc == 308) {
	            String loc = resp.headers().firstValue("Location").orElse(null);
	            resp.body().close();
	            if (loc == null) {
	                throw new VocabularyImportException(
	                        "HTTP " + sc + " without Location while fetching " + current, null);
	            }
	            current = current.resolve(loc);   // handles relative Location values
	            continue;
	        }
	        return resp;
	    }
	    throw new VocabularyImportException("Too many redirects while fetching " + url, null);
	}
	
	public void importVocabulary(String name, String uri, Repository repository, List<RDFSClass> classes, List<RDFSProperty> properties) throws VocabularyImportException {
		getTerms(repository, name, uri, classes, properties);
	}
	
	private static final String PREFIXES = "PREFIX rdfs:<http://www.w3.org/2000/01/rdf-schema#> "
			+ "PREFIX rdf:<http://www.w3.org/1999/02/22-rdf-syntax-ns#> "
			+ "PREFIX owl:<http://www.w3.org/2002/07/owl#> "
			+ "PREFIX skos:<http://www.w3.org/2004/02/skos/core#> ";
	private static final String CLASSES_QUERY_P1 = PREFIXES
			+ "SELECT ?resource ?label ?en_label ?description ?en_description ?definition ?en_definition "
			+ "WHERE { "
			+ "?resource rdf:type ?type . "
			+ "OPTIONAL {?resource rdfs:label ?label.} "
			+ "OPTIONAL {?resource rdfs:label ?en_label. FILTER langMatches( lang(?en_label), \"EN\" )  } "
			+ "OPTIONAL {?resource rdfs:comment ?description.} "
			+ "OPTIONAL {?resource rdfs:comment ?en_description. FILTER langMatches( lang(?en_description), \"EN\" )  } "
			+ "OPTIONAL {?resource skos:definition ?definition.} "
			+ "OPTIONAL {?resource skos:definition ?en_definition. FILTER langMatches( lang(?en_definition), \"EN\" )  } "
			+ "VALUES ?type { rdfs:Class owl:Class } "
			+ "FILTER STRSTARTS(str(?resource), \"";
	private static final String CLASSES_QUERY_P2 = "\")}";

	private static final String PROPERTIES_QUERY_P1 = PREFIXES
			+ "SELECT ?resource ?label ?en_label ?description ?en_description ?definition ?en_definition "
			+ "WHERE { "
			+ "?resource rdf:type rdf:Property . "
			+ "OPTIONAL {?resource rdfs:label ?label.} "
			+ "OPTIONAL {?resource rdfs:label ?en_label. FILTER langMatches( lang(?en_label), \"EN\" )  } "
			+ "OPTIONAL {?resource rdfs:comment ?description.} "
			+ "OPTIONAL {?resource rdfs:comment ?en_description. FILTER langMatches( lang(?en_description), \"EN\" )  } "
			+ "OPTIONAL {?resource skos:definition ?definition.} "
			+ "OPTIONAL {?resource skos:definition ?en_definition. FILTER langMatches( lang(?en_definition), \"EN\" )  } "
			+ "FILTER STRSTARTS(str(?resource), \"";
	private static final String PROPERTIES_QUERY_P2 = "\")}";

	private Repository getModel(String url) throws VocabularyImportException {
	    Repository repository = null;
	    try {
	        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
	                .header("Accept", ACCEPT)
	                .header("User-Agent", "open-refine-rdf-extension")
	                .timeout(java.time.Duration.ofSeconds(60))
	                .GET()
	                .build();
	        HttpResponse<InputStream> resp = fetch(url, ACCEPT);

	        try (InputStream in = resp.body()) {
	            if (resp.statusCode() / 100 != 2) {
					String loc = resp.headers().firstValue("Location").orElse("-");
					    throw new VocabularyImportException(
					            "HTTP " + resp.statusCode() + " while fetching " + url
					            + " (final URI: " + resp.uri() + ", Location: " + loc + ")", null);	            
				}

	            String ct = resp.headers().firstValue("Content-Type")
		        .map(c -> c.split(";")[0].trim().toLowerCase())
		        .orElse("");

				if (ct.equals("text/html") || ct.equals("application/xhtml+xml")) {
				    throw new VocabularyImportException(
				            "Server returned HTML, not RDF, for " + resp.uri()
				            + ". Try a direct link to an RDF file (.rdf, .ttl, .nt, .jsonld).", null);
				}

				RDFFormat format = Rio.getParserFormatForMIMEType(ct)
				        .or(() -> Rio.getParserFormatForFileName(resp.uri().getPath()))
				        .orElse(RDFFormat.RDFXML);

	            repository = new SailRepository(
	                    new ForwardChainingRDFSInferencer(new MemoryStore()));
	            repository.init();

	            try (RepositoryConnection con = repository.getConnection()) {
	                con.add(in, resp.uri().toString(), format);
	            }
	        }
	        return repository;
	    } catch (Throwable e) {
	        if (repository != null) {
	            repository.shutDown();
	        }
	        if (e instanceof VocabularyImportException) {
	            throw (VocabularyImportException) e;
	        }
	        if (e instanceof InterruptedException) {
	            Thread.currentThread().interrupt();
	        }
	        throw new VocabularyImportException("Unable to import vocabulary from " + url, e);
	    }
    }

	protected void getTerms(Repository repos, String name, String uri, List<RDFSClass> classes, List<RDFSProperty> properties) throws VocabularyImportException {
		try {
			RepositoryConnection con = repos.getConnection();
			try {
				TupleQuery query = con.prepareTupleQuery(QueryLanguage.SPARQL,CLASSES_QUERY_P1 + uri + CLASSES_QUERY_P2);
				TupleQueryResult res = query.evaluate();

				Set<String> seen = new HashSet<String>();
				while (res.hasNext()) {
					BindingSet solution = res.next();
					String clazzURI = solution.getValue("resource").stringValue();
					if (seen.contains(clazzURI)) {
						continue;
					}
					seen.add(clazzURI);
					String label = getFirstNotNull(new Value[] {
							solution.getValue("en_label"),
							solution.getValue("label") });
					String description = getFirstNotNull(new Value[] {
							solution.getValue("en_definition"),
							solution.getValue("definition"),
							solution.getValue("en_description"),
							solution.getValue("description") });
					RDFSClass clazz = new RDFSClass(clazzURI, label,
							description, name, uri);
					classes.add(clazz);
				}
				
				query = con.prepareTupleQuery(QueryLanguage.SPARQL,PROPERTIES_QUERY_P1 + uri + PROPERTIES_QUERY_P2);
				res = query.evaluate();
				seen = new HashSet<String>();
				while (res.hasNext()) {
					BindingSet solution = res.next();
					String propertyUri = solution.getValue("resource").stringValue();
					if (seen.contains(propertyUri)) {
						continue;
					}
					seen.add(propertyUri);
					String label = getFirstNotNull(new Value[] {
							solution.getValue("en_label"),
							solution.getValue("label") });
					String description = getFirstNotNull(new Value[] {
							solution.getValue("en_definition"),
							solution.getValue("definition"),
							solution.getValue("en_description"),
							solution.getValue("description") });
					RDFSProperty prop = new RDFSProperty(propertyUri, label,
							description, name, uri);
					properties.add(prop);
				}

			} catch (Exception ex) {
				throw new VocabularyImportException("Error while processing vocabulary retrieved from " + uri, ex);
			} finally {
				con.close();
			}
		} catch (RepositoryException ex) {
			throw new VocabularyImportException("Error while processing vocabulary retrieved from " + uri,ex);
		}
	}
	
	private String getFirstNotNull(Value[] values) {
		String s = null;
		for (int i = 0; i < values.length; i++) {
			s = getString(values[i]);
			if (s != null) {
				break;
			}
		}
		return s;
	}

	private String getString(Value v) {
		if (v != null) {
			return v.stringValue();
		}
		return null;
	}
}

package org.deri.grefine.reconcile.rdf.executors;

import java.util.Collections;
import java.io.IOException;

import org.apache.jena.query.ResultSetFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonGenerationException;

import org.apache.jena.query.ResultSet;
import org.apache.jena.sparql.engine.http.QueryExceptionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;

public class VirtuosoRemoteQueryExecutor extends RemoteQueryExecutor {

    public VirtuosoRemoteQueryExecutor(String sparqlEndpointUrl, String defaultGraphUri) {
        super(sparqlEndpointUrl, defaultGraphUri);
    }

    private static final int MAX_ATTEMPTS = 4;
    private static final long INITIAL_BACKOFF_MILLIS = 1000;

    @Override
    public ResultSet sparql(String sparql) {
        long backoff = INITIAL_BACKOFF_MILLIS;
        for (int attempt = 1; ; attempt++) {
            try {
                return execute(sparql);
            } catch (QueryExceptionHTTP e) {
                //only "Too Many Requests" is worth repeating
                if (e.getStatusCode() != 429 || attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                backoff *= 2;
            }
        }
    }

    private ResultSet execute(String sparql) {
        // we use QueryEngineHTTP to skip query validation as Virtuoso
        // needs non-standardised extensions and will not pass ARQ validation
    	QueryExecutionHTTPBuilder qBuilder = QueryExecutionHTTPBuilder.service(sparqlEndpointUrl);
    	qBuilder.addDefaultGraphURI(defaultGraphUri);
    	qBuilder.queryString(sparql);
            QueryExecutionHTTP qExec = qBuilder.build();
            ResultSet results = null;
            try {
                ResultSet res = qExec.execSelect();
                results = ResultSetFactory.copyResults(res);
            } finally {
                qExec.close();
            }

        return results;
    }

    @Override
    public void write(JsonGenerator writer) throws JsonGenerationException, IOException {
        writer.writeStartObject();
        writer.writeStringField("type", "remote-virtuoso");
        writer.writeStringField("sparql-url", sparqlEndpointUrl);
        if (defaultGraphUri != null) {
            writer.writeStringField("default-graph-uri", defaultGraphUri);
        }
        writer.writeEndObject();
    }
}

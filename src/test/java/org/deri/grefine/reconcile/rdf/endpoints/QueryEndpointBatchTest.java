package org.deri.grefine.reconcile.rdf.endpoints;

import static org.testng.Assert.assertEquals;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonGenerator;
import com.google.common.collect.ImmutableList;

import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.ResultSetFactory;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.deri.grefine.reconcile.model.ReconciliationCandidate;
import org.deri.grefine.reconcile.model.ReconciliationRequest;
import org.deri.grefine.reconcile.rdf.executors.QueryExecutor;
import org.deri.grefine.reconcile.rdf.factories.VirtuosoSparqlQueryFactory;
import org.testng.annotations.Test;

public class QueryEndpointBatchTest {

    @Test
    public void typesOfAllNamesAreFetchedInOneQuery() {
        final Model model = ModelFactory.createDefaultModel();
        for (String name : new String[] {"Albania", "Algeria"}) {
            model.createResource("http://example.org/" + name)
                    .addProperty(RDFS.label, name, "en")
                    .addProperty(RDF.type, model.createResource("http://example.org/Country"));
        }
        final List<String> queries = new ArrayList<String>();
        QueryExecutor executor = new QueryExecutor() {
            public ResultSet sparql(String sparql) {
                queries.add(sparql);
                try (QueryExecution exec = QueryExecutionFactory.create(sparql, model)) {
                    return ResultSetFactory.copyResults(exec.execSelect());
                }
            }
            public void save(String serviceId, FileOutputStream out) {}
            public void write(JsonGenerator writer) {}
            public void initialize(InputStream in) {}
        };

        Map<String, ReconciliationRequest> requests = new LinkedHashMap<String, ReconciliationRequest>();
        requests.put("q0", new ReconciliationRequest("Albania", 3));
        requests.put("q1", new ReconciliationRequest("Algeria", 3));
        Map<String, List<ReconciliationCandidate>> results = new QueryEndpointImpl(new VirtuosoSparqlQueryFactory(), executor)
                .reconcileBatch(requests, ImmutableList.of(RDFS.label.getURI()), 0.9, new HashMap<String, RuntimeException>());

        //two exact lookups and one type query
        assertEquals(queries.size(), 3);
        assertEquals(results.get("q0").get(0).getTypes(), new String[] {"http://example.org/Country"});
        assertEquals(results.get("q1").get(0).getTypes(), new String[] {"http://example.org/Country"});
    }
}

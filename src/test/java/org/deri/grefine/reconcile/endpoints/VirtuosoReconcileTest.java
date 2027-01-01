package org.deri.grefine.reconcile.endpoints;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import com.google.common.collect.ImmutableList;

import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.ResultSetFactory;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.deri.grefine.reconcile.model.ReconciliationCandidate;
import org.deri.grefine.reconcile.model.ReconciliationRequest;
import org.deri.grefine.reconcile.rdf.factories.VirtuosoSparqlQueryFactory;
import org.testng.annotations.Test;

/**
 * bif:contains only runs on Virtuoso, so the text search itself is not executed here
 */
public class VirtuosoReconcileTest {

    private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
    private final VirtuosoSparqlQueryFactory factory = new VirtuosoSparqlQueryFactory();
    private final ImmutableList<String> props = ImmutableList.of(LABEL);

    private ResultSet run(String sparql, String... entityLabelPairs) {
        Model model = ModelFactory.createDefaultModel();
        for (int i = 0; i < entityLabelPairs.length; i += 2) {
            model.createResource("http://example.org/" + entityLabelPairs[i])
                    .addProperty(model.createProperty(LABEL), entityLabelPairs[i + 1], "en");
        }
        try (QueryExecution exec = QueryExecutionFactory.create(sparql, model)) {
            return ResultSetFactory.copyResults(exec.execSelect());
        }
    }

    @Test
    public void exactQueryFindsOnlyTheExactLabel() {
        ReconciliationRequest request = new ReconciliationRequest("Armenia", 3);
        String sparql = factory.getExactMatchReconciliationSparqlQuery(request, props);
        List<ReconciliationCandidate> found = factory.wrapReconciliationResultset(
                run(sparql, "Armenia", "Armenia", "Party", "United Armenia Party (Armenia)"),
                "Armenia", props, 3, 0.9);
        assertEquals(found.size(), 1);
        assertEquals(found.get(0).getId(), "http://example.org/Armenia");
        assertTrue(found.get(0).isMatch());
    }

    @Test
    public void exactQueryEscapesQuotes() {
        String name = "The \"Best\" \\ one";
        ReconciliationRequest request = new ReconciliationRequest(name, 3);
        ResultSet result = run(factory.getExactMatchReconciliationSparqlQuery(request, props), "x", name);
        assertTrue(result.hasNext());
    }

    @Test
    public void ranksAllRowsBeforeTrimmingAndFlagsOnlyRealMatches() {
        String sparql = "SELECT ?entity ?label WHERE { VALUES (?entity ?label) {"
                + "(<http://e/a> \"Armenia Party\") (<http://e/b> \"Armenia Army\") "
                + "(<http://e/c> \"Armenia\") (<http://e/d> \"Armenian resistance\") } }";
        List<ReconciliationCandidate> found = factory.wrapReconciliationResultset(
                run(sparql), "Armenia", props, 3, 0.9);
        assertEquals(found.size(), 3);
        assertEquals(found.get(0).getId(), "http://e/c");
        assertTrue(found.get(0).isMatch());
        assertFalse(found.get(1).isMatch());
        assertFalse(found.get(2).isMatch());
    }

    @Test
    public void textSearchDropsPunctuation() {
        String sparql = factory.getReconciliationSparqlQuery(new ReconciliationRequest("Gambia, The", 3), props);
        assertTrue(sparql.contains("'+Gambia +The'"));
    }
}

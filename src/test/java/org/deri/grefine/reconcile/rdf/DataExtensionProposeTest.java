package org.deri.grefine.reconcile.rdf;

import static org.testng.Assert.assertEquals;

import java.util.function.Function;

import com.google.common.collect.ImmutableList;

import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.ResultSetFactory;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.testng.annotations.Test;

public class DataExtensionProposeTest {

    private int propose(String instanceType, String requestedType) {
        Model model = ModelFactory.createDefaultModel();
        model.createResource("http://example.org/a")
                .addProperty(RDF.type, model.createResource(instanceType))
                .addProperty(RDFS.label, "a");
        Function<String, ResultSet> sparql = query -> {
            try (QueryExecution exec = QueryExecutionFactory.create(query, model)) {
                return ResultSetFactory.copyResults(exec.execSelect());
            }
        };
        return new DataExtension(sparql, ImmutableList.of(RDFS.label.getURI()), uri -> uri)
                .propose(requestedType, 50).get("properties").size();
    }

    @Test
    public void proposesPropertiesOfInstances() {
        assertEquals(propose("http://example.org/Country", "http://example.org/Country"), 2);
    }

    @Test
    public void fallsBackToHashNamespace() {
        assertEquals(propose("http://example.org/ns#Country", "http://example.org/ns"), 2);
    }
}

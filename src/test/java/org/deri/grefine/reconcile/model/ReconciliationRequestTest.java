package org.deri.grefine.reconcile.model;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import org.testng.Assert;
import org.testng.annotations.Test;

public class ReconciliationRequestTest {

    @Test
    public void valueOfReadsEveryProperty() throws IOException {
        String json = "{\"query\":\"x\",\"properties\":["
                + "{\"pid\":\"http://example.org/p1\",\"v\":\"one\"},"
                + "{\"pid\":\"http://example.org/p2\",\"v\":{\"id\":\"http://example.org/two\"}}]}";

        Set<String> actual = new HashSet<String>();
        for (ReconciliationRequestContext.PropertyContext p
                : ReconciliationRequest.valueOf(json).getContext().getProperties()) {
            actual.add(p.getPid() + " " + p.getV().asSparqlValue());
        }

        Set<String> expected = new HashSet<String>();
        expected.add("http://example.org/p1 'one'");
        expected.add("http://example.org/p2 <http://example.org/two>");
        Assert.assertEquals(actual, expected);
    }
}

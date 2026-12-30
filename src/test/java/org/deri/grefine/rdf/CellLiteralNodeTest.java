package org.deri.grefine.rdf;

import java.io.IOException;

import org.deri.grefine.util.TestUtils;
import org.testng.annotations.Test;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.testng.Assert.assertEquals;

public class CellLiteralNodeTest {
	private ObjectMapper mapper = new ObjectMapper();
	
	@Test
	public void serializeCellLiteralNode() throws JsonParseException, JsonMappingException, IOException {
		String json = "{\n" + 
				"       \"columnName\" : \"my column\",\n" + 
				"       \"expression\" : \"value.strip()\",\n" + 
				"       \"isRowNumberCell\" : true,\n" + 
				"       \"lang\" : \"en\",\n" + 
				"       \"nodeType\" : \"cell-as-literal\",\n" + 
				"       \"valueType\" : \"http://owl.thing/\"\n" + 
				"     }";
		CellLiteralNode node = mapper.readValue(json, CellLiteralNode.class);
		TestUtils.isSerializedTo(node, json);
	}
	
	@Test
	public void serializeCellLiteralNodeNoColumnName() throws JsonParseException, JsonMappingException, IOException {
		String json = "{\n" + 
				"       \"expression\" : \"value.strip()\",\n" + 
				"       \"isRowNumberCell\" : true,\n" + 
				"       \"lang\" : \"en\",\n" + 
				"       \"nodeType\" : \"cell-as-literal\",\n" + 
				"       \"valueType\" : \"http://owl.thing/\"\n" + 
				"     }";
		CellLiteralNode node = mapper.readValue(json, CellLiteralNode.class);
		TestUtils.isSerializedTo(node, json);
	}
	
	@Test
	public void serializeCellLiteralNodeNoLang() throws JsonParseException, JsonMappingException, IOException {
		String json = "{\n" + 
				"       \"columnName\" : \"my column\",\n" + 
				"       \"expression\" : \"value.strip()\",\n" + 
				"       \"isRowNumberCell\" : true,\n" + 
				"       \"nodeType\" : \"cell-as-literal\",\n" + 
				"       \"valueType\" : \"http://owl.thing/\"\n" + 
				"     }";
		CellLiteralNode node = mapper.readValue(json, CellLiteralNode.class);
		TestUtils.isSerializedTo(node, json);
	}
	
	@Test
	public void serializeCellLiteralNodeNoType() throws JsonParseException, JsonMappingException, IOException {
		String json = "{\n" + 
				"       \"columnName\" : \"my column\",\n" + 
				"       \"expression\" : \"value.strip()\",\n" + 
				"       \"isRowNumberCell\" : true,\n" + 
				"       \"lang\" : \"en\",\n" + 
				"       \"nodeType\" : \"cell-as-literal\"\n" +  
				"     }";
		CellLiteralNode node = mapper.readValue(json, CellLiteralNode.class);
		TestUtils.isSerializedTo(node, json);
	}

	@Test
	public void dateTimeKeepsZeroSeconds() {
		assertEquals("2020-02-26T00:00:00Z",
				CellLiteralNode.toLexicalForm(java.time.OffsetDateTime.parse("2020-02-26T00:00Z"),
					"http://www.w3.org/2001/XMLSchema#dateTime"));
	}

	@Test
	public void dateDropsTime() {
		assertEquals("2020-02-26",
				CellLiteralNode.toLexicalForm(java.time.OffsetDateTime.parse("2020-02-26T13:45Z"),
						"http://www.w3.org/2001/XMLSchema#date"));
	}
}

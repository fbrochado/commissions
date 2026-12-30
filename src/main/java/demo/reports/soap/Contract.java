package demo.reports.soap;

import java.util.Optional;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Source;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/** reports-types.xsd at run time, plus the few DOM helpers the endpoint needs. */
@Component
class Contract {
  static final String NS = "urn:demo:reports:v1";
  private static final String CURRENT_ELEMENT = "http://apache.org/xml/properties/dom/current-element-node";

  /** field is the element at fault, or null. */
  record Violation(String field, String message) {}

  private final Schema schema;

  Contract() throws Exception {
    SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
    factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
    factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
    schema = factory.newSchema(new ClassPathResource("contracts/reports-types.xsd").getURL());
  }

  /** The first way the payload breaks the contract. */
  Optional<Violation> check(Source payload) throws Exception {
    Validator validator = schema.newValidator();
    Violation[] first = new Violation[1];
    validator.setErrorHandler(new ErrorHandler() {
      @Override public void warning(SAXParseException e) {}
      @Override public void error(SAXParseException e) {
        if (first[0] == null) first[0] = new Violation(currentElement(validator), withoutCode(e.getMessage()));
      }
      @Override public void fatalError(SAXParseException e) throws SAXException { throw e; }
    });
    validator.validate(payload);
    return Optional.ofNullable(first[0]);
  }

  private static String currentElement(Validator validator) {
    try {
      return validator.getProperty(CURRENT_ELEMENT) instanceof Node node ? node.getLocalName() : null;
    } catch (SAXException notADomSource) {
      return null;
    }
  }

  /** "cvc-pattern-valid: Value …" says the same without the rule's code. */
  private static String withoutCode(String message) { return message.replaceFirst("^cvc-[\\w.\\-]+: ", ""); }

  static Element element(String name) {
    try {
      Document document = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
      Element root = document.createElementNS(NS, "r:" + name);
      document.appendChild(root);
      return root;
    } catch (ParserConfigurationException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Adds a child, or nothing when the value is null (an optional element). */
  static void add(Element parent, String name, Object value) {
    if (value != null) addGroup(parent, name).setTextContent(value.toString());
  }

  static Element addGroup(Element parent, String name) {
    return (Element) parent.appendChild(parent.getOwnerDocument().createElementNS(NS, "r:" + name));
  }

  /** Null when the optional element is absent. */
  static String text(Element parent, String name) {
    for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element && name.equals(child.getLocalName())) return child.getTextContent();
    }
    return null;
  }
}

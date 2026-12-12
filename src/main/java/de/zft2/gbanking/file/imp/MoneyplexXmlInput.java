package de.zft2.gbanking.file.imp;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.xml.sax.SAXException;

final class MoneyplexXmlInput {

	private static final Logger log = LogManager.getLogger(MoneyplexXmlInput.class);
	private static final Pattern XML_DECLARATION = Pattern.compile("\\A<\\?xml\\s[^?]*\\?>");
	// The old Windows writer could replace an embedded BOM with '?'.
	private static final Pattern LEGACY_WRAPPER = Pattern.compile("\\A\\s*<KONTEN>\\s*[\\uFEFF?]?(?=<\\?xml\\s)");
	private static final String END_ACCOUNTS = "</KONTEN>";

	private MoneyplexXmlInput() {
	}

	static void prepare(Path source, Path target) throws IOException, SAXException {
		XMLInputFactory factory = XMLInputFactory.newFactory();
		factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
		try {
			byte[] bytes = Files.readAllBytes(source);
			XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes));
			String encoding;
			try {
				encoding = reader.getEncoding();
			} finally {
				reader.close();
			}
			Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
			String xml = decode(bytes, charset, source);
			if (xml.startsWith("\uFEFF")) {
				xml = xml.substring(1);
			}
			Matcher wrapper = LEGACY_WRAPPER.matcher(xml);
			boolean legacyWrapper = wrapper.find() && xml.stripTrailing().endsWith(END_ACCOUNTS);
			if (legacyWrapper) {
				// Earlier imports placed the XML declaration inside an additional KONTEN element.
				xml = xml.substring(wrapper.end(), xml.lastIndexOf(END_ACCOUNTS));
				log.warn("Removing legacy XML import wrapper from working copy. file={}", source.getFileName());
			}
			String root = firstElement(factory, xml);
			if (legacyWrapper && !"KONTEN".equals(root) && !"KONTO".equals(root)) {
				throw new SAXException("Unexpected root element in legacy Moneyplex XML");
			}
			Matcher declaration = XML_DECLARATION.matcher(xml);
			int bodyStart = declaration.find() ? declaration.end() : 0;
			String prolog = xml.substring(0, bodyStart)
					.replaceFirst("encoding\\s*=\\s*(['\"])[^'\"]*\\1", "encoding=\"UTF-8\"");
			String body = xml.substring(bodyStart);
			if ("KONTO".equals(root)) {
				body = "<KONTEN>\n" + body + "\n" + END_ACCOUNTS;
				log.debug("Adding account root to XML working copy. file={}", source.getFileName());
			}
			Files.writeString(target, prolog + body, StandardCharsets.UTF_8);
		} catch (XMLStreamException exception) {
			throw new SAXException(exception.getMessage(), exception);
		}
	}

	private static String decode(byte[] bytes, Charset charset, Path source) throws CharacterCodingException {
		try {
			return charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
		} catch (CharacterCodingException exception) {
			String signature = new String(bytes, StandardCharsets.ISO_8859_1);
			if (!StandardCharsets.UTF_8.equals(charset) || !LEGACY_WRAPPER.matcher(signature).find()
					|| !signature.stripTrailing().endsWith(END_ACCOUNTS)) {
				throw exception;
			}
			// The legacy Windows writer used its default charset despite the UTF-8 declaration.
			log.warn("Recovering Windows-1252 encoding of legacy XML import working copy. file={}", source.getFileName());
			return Charset.forName("windows-1252").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
		}
	}

	private static String firstElement(XMLInputFactory factory, String xml) throws XMLStreamException {
		XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
		try {
			while (reader.hasNext()) {
				if (reader.next() == XMLStreamConstants.START_ELEMENT) {
					return reader.getLocalName();
				}
			}
			throw new XMLStreamException("Missing XML root element");
		} finally {
			reader.close();
		}
	}
}

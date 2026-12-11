package de.zft2.gbanking.tenant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.zft2.gbanking.BaseMessages;

public final class DirectoryMarker {

	static final String FILE_NAME = "gbanking.active.properties";
	private static final int MAX_FILE_BYTES = 16 * 1024;
	private static final Logger log = LogManager.getLogger(DirectoryMarker.class);
	private final Path file;
	private final byte[] content;

	private DirectoryMarker(Path file, byte[] content) {
		this.file = file;
		this.content = content;
	}

	public static String occupiedDetails(Path directory) throws IOException {
		Path file = directory.resolve(FILE_NAME);
		return Files.notExists(file, LinkOption.NOFOLLOW_LINKS) ? "" : new Conflict(file, read(file)).details();
	}

	static DirectoryMarker create(Path directory, Predicate<Conflict> confirmRelease) throws IOException {
		Path file = directory.resolve(FILE_NAME);
		if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
			Conflict conflict = new Conflict(file, read(file));
			if (!confirmRelease.test(conflict)) {
				throw conflict;
			}
			if (!Arrays.equals(conflict.content, read(file))) {
				throw new IOException("The directory marker changed; retry selection: " + file);
			}
			Files.delete(file);
		}
		byte[] content = metadata();
		// CREATE_NEW also rejects a marker that appeared after the initial check.
		try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
			ByteBuffer buffer = ByteBuffer.wrap(content);
			while (buffer.hasRemaining()) {
				channel.write(buffer);
			}
			channel.force(true);
		} catch (FileAlreadyExistsException exception) {
			throw new Conflict(file, read(file));
		}
		return new DirectoryMarker(file, content);
	}

	void remove() throws IOException {
		if (!Arrays.equals(content, read(file))) {
			throw new IOException("The directory marker no longer belongs to this instance: " + file);
		}
		Files.delete(file);
	}

	private static byte[] read(Path file) throws IOException {
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
			throw new IOException("Invalid directory marker: " + file);
		}
		try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
			if (bytes.length > MAX_FILE_BYTES) {
				throw new IOException("Directory marker is too large: " + file);
			}
			return bytes;
		}
	}

	private static byte[] metadata() throws IOException {
		Properties properties = new Properties();
		properties.setProperty("instanceId", UUID.randomUUID().toString());
		properties.setProperty("startedAt", ProcessHandle.current().info().startInstant().orElseGet(() -> Instant.now()).toString());
		properties.setProperty("computer", "");
		properties.setProperty("ip", "");
		try {
			InetAddress local = InetAddress.getLocalHost();
			properties.setProperty("computer", local.getHostName());
			properties.setProperty("ip", local.getHostAddress());
		} catch (UnknownHostException exception) {
			log.warn("Could not determine local computer name and IP for directory marker", exception);
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (var writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
			properties.store(writer, "GBanking active directory session");
		}
		return bytes.toByteArray();
	}

	public static final class Conflict extends IOException implements BaseMessages {
		private static final long serialVersionUID = 1L;
		private final byte[] content;
		private final Properties properties = new Properties();

		private Conflict(Path file, byte[] content) throws IOException {
			super("Existing directory session marker: " + file);
			this.content = content;
			try {
				properties.load(new StringReader(new String(content, StandardCharsets.UTF_8)));
			} catch (IllegalArgumentException exception) {
				properties.clear();
				log.warn("Invalid directory marker metadata in {}", file, exception);
			}
		}

		public String details() {
			return getText("UI_DIRECTORY_MARKER_OWNER", value("startedAt"), value("computer"), value("ip"));
		}

		private String value(String key) {
			String value = properties.getProperty(key);
			return value == null || value.isBlank() ? getText("UI_DIRECTORY_MARKER_UNKNOWN") : value;
		}
	}
}

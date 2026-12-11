package de.zft2.gbanking.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TenantLockTest {

	@TempDir
	private Path tempDir;

	@Test
	void shouldPreventSecondLockForSameTenantDirectory() throws Exception {
		Path tenantDirectory = tempDir.resolve("tenant-a");

		try (TenantLock lock = TenantLock.tryAcquire(tenantDirectory).orElseThrow()) {
			Optional<TenantLock> secondLock = TenantLock.tryAcquire(tenantDirectory);

			assertTrue(secondLock.isEmpty());
			assertTrue(Files.exists(lock.getLockFile()));
			Properties marker = new Properties();
			marker.load(new StringReader(Files.readString(tenantDirectory.resolve(DirectoryMarker.FILE_NAME))));
			assertFalse(marker.getProperty("instanceId").isBlank());
			assertFalse(marker.getProperty("startedAt").isBlank());
			assertTrue(TenantLock.tryAcquire(tenantDirectory, conflict -> {
				throw new AssertionError("Native locks must not offer marker release");
			}).isEmpty());
		}
		assertFalse(Files.exists(tenantDirectory.resolve(DirectoryMarker.FILE_NAME)));
	}

	@Test
	void shouldAllowLockAgainAfterRelease() throws Exception {
		Path tenantDirectory = tempDir.resolve("tenant-a");
		Path lockFile;
		try (TenantLock firstLock = TenantLock.tryAcquire(tenantDirectory).orElseThrow()) {
			lockFile = firstLock.getLockFile();
		}

		try (TenantLock secondLock = TenantLock.tryAcquire(tenantDirectory).orElseThrow()) {
			assertEquals(lockFile, secondLock.getLockFile());
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "startedAt=yesterday\ncomputer=other-pc\nip=192.0.2.1", "broken=\\uXXXX", "" })
	void existingMarkerShouldRequireExplicitReleaseEvenWithInvalidMetadata(String content) throws Exception {
		Path marker = tempDir.resolve(DirectoryMarker.FILE_NAME);
		Files.writeString(marker, content);
		var conflict = assertThrows(DirectoryMarker.Conflict.class, () -> TenantLock.tryAcquire(tempDir));
		if (content.startsWith("startedAt")) {
			assertTrue(conflict.details().contains("other-pc"));
			assertTrue(conflict.details().contains("192.0.2.1"));
		}
		assertEquals(content, Files.readString(marker));
		try (TenantLock lock = TenantLock.tryAcquire(tempDir, occupied -> true).orElseThrow()) {
			assertTrue(lock.isFor(tempDir));
			assertNotEquals(content, Files.readString(marker));
		}
		assertFalse(Files.exists(marker));
	}

	@Test
	void changedMarkerShouldNotBeRemovedAfterConfirmationOrAtShutdown() throws Exception {
		Path marker = tempDir.resolve(DirectoryMarker.FILE_NAME);
		Files.writeString(marker, "computer=first");
		assertThrows(IOException.class, () -> TenantLock.tryAcquire(tempDir, conflict -> {
			try {
				Files.writeString(marker, "computer=second");
			} catch (IOException exception) {
				throw new java.io.UncheckedIOException(exception);
			}
			return true;
		}));
		assertEquals("computer=second", Files.readString(marker));
		TenantLock lock = TenantLock.tryAcquire(tempDir, conflict -> true).orElseThrow();
		Files.writeString(marker, "computer=third");
		assertThrows(IOException.class, () -> lock.close());
		assertEquals("computer=third", Files.readString(marker));
		try (TenantLock reacquired = TenantLock.tryAcquire(tempDir, conflict -> true).orElseThrow()) {
			assertTrue(reacquired.isFor(tempDir));
		}
	}

	@Test
	void unsafeCloseShouldRetainMarkerButReleaseNativeLock() throws Exception {
		TenantLock lock = TenantLock.tryAcquire(tempDir).orElseThrow();
		Path marker = tempDir.resolve(DirectoryMarker.FILE_NAME);
		String original = Files.readString(marker);
		lock.retainMarker();
		lock.close();
		assertEquals(original, Files.readString(marker));
		assertThrows(DirectoryMarker.Conflict.class, () -> TenantLock.tryAcquire(tempDir));
		try (TenantLock recovered = TenantLock.tryAcquire(tempDir, conflict -> true).orElseThrow()) {
			assertTrue(recovered.isFor(tempDir));
		}
	}
}

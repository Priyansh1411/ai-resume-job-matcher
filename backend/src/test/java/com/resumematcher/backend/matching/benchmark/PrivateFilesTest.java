package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** R5: private evaluation files are owner-only from creation, never chmod-ed afterwards. */
class PrivateFilesTest {

	@TempDir
	Path temp;

	private static String permissions(Path p) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
	}

	@Test
	void directoriesAreCreatedOwnerOnlyAtEveryLevel() throws IOException {
		Path dir = PrivateFiles.directory(temp.resolve("batch5c/reports/p2"));
		assertThat(permissions(temp.resolve("batch5c"))).isEqualTo("rwx------");
		assertThat(permissions(temp.resolve("batch5c/reports"))).isEqualTo("rwx------");
		assertThat(permissions(dir)).isEqualTo("rwx------");
	}

	@Test
	void anExistingDirectoryOthersCanOpenIsRefusedNotChanged() throws IOException {
		Path open = Files.createDirectory(temp.resolve("open"));
		Files.setPosixFilePermissions(open, PosixFilePermissions.fromString("rwxr-xr-x"));
		assertThatThrownBy(() -> PrivateFiles.directory(open)).hasMessageContaining("accessible to group or others");
		assertThat(permissions(open)).isEqualTo("rwxr-xr-x");
	}

	@Test
	void aLinkIsRefused() throws IOException {
		Path real = PrivateFiles.directory(temp.resolve("real"));
		Path link = Files.createSymbolicLink(temp.resolve("link"), real);
		assertThatThrownBy(() -> PrivateFiles.directory(link)).hasMessageContaining("not a link");
	}

	@Test
	void filesAreOwnerOnlyAndNeverReplaced() throws IOException {
		Path file = temp.resolve("batch5c/cache/a.json");
		PrivateFiles.writeNew(file, "{}".getBytes(StandardCharsets.UTF_8));
		assertThat(permissions(file)).isEqualTo("rw-------");
		assertThatThrownBy(() -> PrivateFiles.writeNew(file, "{\"x\":1}".getBytes(StandardCharsets.UTF_8)))
				.isInstanceOf(FileAlreadyExistsException.class);
		assertThat(Files.readString(file)).isEqualTo("{}");
	}

	@Test
	void atomicWritesLeaveNoTemporaryFileAndAreOwnerOnly() throws IOException {
		Path file = temp.resolve("batch5c/cache/b.json");
		PrivateFiles.writeAtomically(file, "first".getBytes(StandardCharsets.UTF_8));
		PrivateFiles.writeAtomically(file, "second".getBytes(StandardCharsets.UTF_8));
		assertThat(Files.readString(file)).isEqualTo("second");
		assertThat(permissions(file)).isEqualTo("rw-------");
		try (Stream<Path> listing = Files.list(file.getParent())) {
			assertThat(listing.map(p -> p.getFileName().toString())).containsExactly("b.json");
		}
	}

	@Test
	void numberedReportsNeverOverwrite() throws IOException {
		Path dir = PrivateFiles.directory(temp.resolve("reports"));
		byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
		assertThat(PrivateFiles.writeNewNumbered(dir, "r", bytes).getFileName().toString()).isEqualTo("r.json");
		assertThat(PrivateFiles.writeNewNumbered(dir, "r", bytes).getFileName().toString()).isEqualTo("r-2.json");
		assertThat(PrivateFiles.writeNewNumbered(dir, "r", bytes).getFileName().toString()).isEqualTo("r-3.json");
	}

	@Test
	void problemsNameExposedEntriesAndLinksByRelativePathOnly() throws IOException {
		Path root = PrivateFiles.directory(temp.resolve("root"));
		assertThat(PrivateFiles.problems(root)).isEmpty();
		Path readable = Files.writeString(root.resolve("readable.json"), "secret content");
		Files.setPosixFilePermissions(readable, PosixFilePermissions.fromString("rw-r--r--"));
		Files.createSymbolicLink(root.resolve("link.json"), readable);
		assertThat(PrivateFiles.problems(root)).containsExactlyInAnyOrder("readable.json is accessible to group or others",
				"link.json is a symbolic link");
		assertThat(PrivateFiles.problems(temp.resolve("absent"))).isEmpty();
	}

}

package com.erneys.code

import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

class GitDeliverySyncTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun cleanTaskMergePreservesBothHistoriesAndRefusesConflicts() {
        val root = temp.newFolder()
        fun write(path: String, text: String) { File(root, path).writeText(text) }
        Git.init().setDirectory(root).setInitialBranch("work").call().use { git ->
            fun commit(message: String): String {
                git.add().addFilepattern(".").call()
                return git.commit().setMessage(message).setAuthor("Fixture", "fixture@example.invalid")
                    .setCommitter("Fixture", "fixture@example.invalid").call().name
            }
            write("a.txt", "base"); write("b.txt", "base")
            val base = commit("base")
            git.branchCreate().setName("remote").call()
            write("a.txt", "local task")
            val local = commit("local")
            git.checkout().setName("remote").call()
            write("b.txt", "remote update")
            val remote = commit("remote")
            git.checkout().setName("work").call()
            val broker = LocalGit(root)
            val merged = broker.mergeTaskCommit(local, remote, base, "Fixture", "fixture@example.invalid", EmptyCoroutineContext)
            assertTrue(broker.isAncestor(local, merged))
            assertTrue(broker.isAncestor(remote, merged))
            assertEquals("local task", File(root, "a.txt").readText())
            assertEquals("remote update", File(root, "b.txt").readText())
            git.checkout().setName("remote").call()
            write("a.txt", "conflicting remote")
            val conflict = commit("conflict")
            git.checkout().setName("work").call()
            // Diverge the same line after the shared history; in-core preview must not modify files.
            write("a.txt", "second local")
            val second = commit("second local")
            assertThrows(GitDeliveryBlocked::class.java) {
                broker.mergeTaskCommit(second, conflict, remote, "Fixture", "fixture@example.invalid", EmptyCoroutineContext)
            }
            assertEquals(second, broker.head())
            assertEquals("second local", File(root, "a.txt").readText())
            assertTrue(broker.dirtyPaths().isEmpty())
        }
    }
}

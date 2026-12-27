package com.hermes.client.data.repository

import com.hermes.client.data.network.HermesGatewayClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatRepositoryTest {
    @Test fun switchSessionModel_uses_direct_session_rpc_and_parses_outcomes() = runTest {
        val client = mockk<HermesGatewayClient>()
        val repo = ChatRepository(client)
        coEvery { client.call("config.set", any()) } returns buildJsonObject {
            put("value", "step 3.7 (flash)")
            put("scope", "session")
            put("warning", "provider warning")
        }
        assertEquals(
            ModelSwitchResult.Applied("step 3.7 (flash)", "provider warning"),
            repo.switchSessionModel("live-1", "openrouter", "step 3.7 (flash)"),
        )
        coVerify { client.call("config.set", match {
            it["key"]?.jsonPrimitive?.content == "model" &&
                it["session_id"]?.jsonPrimitive?.content == "live-1" &&
                it["value"]?.jsonPrimitive?.content ==
                "step 3.7 (flash) --provider openrouter --session" &&
                !it.containsKey("confirm_expensive_model")
        }) }

        coEvery { client.call("config.set", any()) } returns buildJsonObject {
            put("confirm_required", true)
            put("confirm_message", "cost")
        }
        assertEquals(ModelSwitchResult.ConfirmationRequired, repo.switchSessionModel("live-1", "p", "m"))
        coEvery { client.call("config.set", any()) } returns buildJsonObject {
            put("deferred", true)
            put("value", "m")
        }
        assertEquals(ModelSwitchResult.Deferred, repo.switchSessionModel("live-1", "p", "m", confirmed = true))
        coVerify { client.call("config.set", match {
            it["confirm_expensive_model"]?.jsonPrimitive?.content == "true"
        }) }
        coVerify(exactly = 0) { client.call("slash.exec", any()) }
    }

    @Test fun switchSessionModel_rejects_unconfirmed_empty_reply() = runTest {
        val client = mockk<HermesGatewayClient>()
        coEvery { client.call("config.set", any()) } returns buildJsonObject { }
        val error = runCatching { ChatRepository(client).switchSessionModel("live-1", "p", "m") }.exceptionOrNull()
        assertEquals(ModelSwitchUnconfirmedException::class.java, error?.javaClass)
    }

    @Test fun modelSwitchValue_rejects_values_the_upstream_split_parser_cannot_preserve() {
        assertThrows(IllegalArgumentException::class.java) { modelSwitchValue("open router", "opus") }
        assertThrows(IllegalArgumentException::class.java) { modelSwitchValue("openrouter", "opus --global") }
    }

    @Test fun pagedProjectStatusRequiresExactUniqueIdentityAndBoolean() {
        val reply = kotlinx.serialization.json.Json.parseToJsonElement("""
          {"projects":[{"previewSessions":[
            {"id":"active","profile":"p","is_active":true},
            {"id":"wrong","profile":"other","is_active":true},
            {"id":"string","profile":"p","is_active":"true"},
            {"id":"duplicate","profile":"p","is_active":true}
          ],"shelfSessions":[
            {"id":"offpage","profile":"p","is_active":true},
            {"id":"idle","profile":"p","is_active":false},
            {"id":"duplicate","profile":"p","is_active":false}
          ]}]}
        """)
        assertEquals(mapOf("active" to true, "offpage" to true, "idle" to false), projectRunFlags(reply, "p"))
        assertTrue(projectRunFlags(buildJsonObject {}, "p").isEmpty())
    }

    @Test fun activeList_parsesSharedGatewayStatusWithoutAttachingToSession() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call("session.active_list", any()) } returns buildJsonObject {
            put("sessions", buildJsonArray {
                add(buildJsonObject {
                    put("id", "live-1")
                    put("session_key", "stored-1")
                    put("status", "working")
                })
                add(buildJsonObject {
                    put("id", "live-2")
                    put("session_key", "stored-2")
                    put("status", "waiting")
                })
            })
        }

        val snapshot = ChatRepository(client).activeSessions("personal")

        assertEquals(ActiveSessionStatus.WORKING, snapshot.sessions[0].status)
        assertEquals("stored-1", snapshot.sessions[0].storedId)
        assertEquals(ActiveSessionStatus.WAITING, snapshot.sessions[1].status)
        coVerify { client.call("session.active_list", match {
            it["profile"]?.jsonPrimitive?.content == "personal"
        }) }
        coVerify(exactly = 0) { client.call("session.resume", any()) }
    }

    @Test fun activeList_rejectsMalformedSnapshotInsteadOfDeclaringEverySessionIdle() {
        assertThrows(IllegalArgumentException::class.java) {
            parseActiveSessions(buildJsonObject { put("sessions", buildJsonArray {
                add(buildJsonObject { put("session_key", "stored-1"); put("status", "working") })
            }) })
        }
    }
    @Test fun submit_sends_prompt_submit_with_text_and_session() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns JsonPrimitive("ok")
        val repo = ChatRepository(client)

        repo.submit(sessionId = "s1", text = "hello")

        coVerify {
            client.call("prompt.submit", match { it["text"]!!.toString().contains("hello") })
        }
    }

    @Test fun queuedSubmitRequestsNonInterruptingDelivery() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns JsonPrimitive("ok")
        val repo = ChatRepository(client)

        repo.submit(sessionId = "s1", text = "wait", queueOnly = true)
        repo.submit(sessionId = "s1", text = "normal")

        coVerify(exactly = 1) { client.call("prompt.submit", match { it["queued"] == JsonPrimitive(true) }) }
        coVerify(exactly = 1) { client.call("prompt.submit", match { "queued" !in it }) }
    }

    // Regression: a new chat created with no profile is bound to the gateway's DEFAULT profile,
    // so its messages land in a db the (active-profile-scoped) session list never scans → the chat
    // is invisible in both the Android and Desktop apps. session.create MUST carry the active profile.
    @Test fun explicitCreationRejectsUnknownAndMismatchedOwners() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        for (owner in listOf(null, "other")) {
            coEvery { client.call(any(), any()) } returns buildJsonObject {
                put("session_id", "live")
                if (owner != null) put("info", buildJsonObject { put("profile_name", owner) })
            }
            val repo = ChatRepository(client)
            assertTrue(runCatching { repo.createSession("work") }.exceptionOrNull() is IllegalStateException)
            assertTrue(runCatching { repo.resume("stored", "work") }.exceptionOrNull() is IllegalStateException)
        }
    }

    @Test fun createSession_passes_active_profile() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("session_id", "abc"); put("info", buildJsonObject { put("profile_name", "acme") }) }
        val repo = ChatRepository(client)

        val created = repo.createSession(profile = "acme")

        assertEquals("abc", created.id)
        coVerify { client.call("session.create", match { it["profile"]?.jsonPrimitive?.content == "acme" }) }
    }

    // Projects: drilled into a project, the FAB creates IN that folder. Only an explicit cwd is
    // persisted as the workspace upstream; omitted, the chat lands in the launch dir (default project).
    @Test fun createSession_passes_project_cwd_and_reports_resolved_cwd() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject {
            put("session_id", "abc")
            put("info", buildJsonObject { put("cwd", "/Users/me/proj"); put("profile_name", "acme") })
        }
        val repo = ChatRepository(client)

        val created = repo.createSession(profile = "acme", cwd = "/Users/me/proj")

        assertEquals("/Users/me/proj", created.cwd)
        coVerify { client.call("session.create", match { it["cwd"]?.jsonPrimitive?.content == "/Users/me/proj" }) }
    }

    @Test fun createSession_omits_cwd_when_null_and_preserves_owner() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("session_id", "abc"); put("info", buildJsonObject { put("profile_name", "acme") }) }
        val repo = ChatRepository(client)

        val created = repo.createSession(profile = "acme", cwd = null)

        assertEquals(null, created.cwd)
        coVerify { client.call("session.create", match { !it.containsKey("cwd") }) }
    }

    @Test fun moveWorkspace_targets_the_stored_key_with_profile_and_parses_the_answer() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.callWorkspaceMove(any(), any()) } returns buildJsonObject {
            put("cwd", "/Users/me/proj")
            put("branch", "main")
            put("git_repo_root", "/Users/me/proj")
        }
        val repo = ChatRepository(client)

        val info = repo.moveWorkspace(sessionKey = "stored-1", cwd = "/Users/me/proj", profile = "work", deviceId = "mac-a")

        assertEquals("main", info.branch)
        assertEquals("/Users/me/proj", info.gitRepoRoot)
        coVerify {
            client.callWorkspaceMove(
                match {
                    it["session_key"]?.jsonPrimitive?.content == "stored-1" &&
                        it["cwd"]?.jsonPrimitive?.content == "/Users/me/proj" &&
                        it["profile"]?.jsonPrimitive?.content == "work"
                },
                "mac-a",
            )
        }
    }

    @Test fun createSession_omits_blank_profile() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("session_id", "abc") }
        val repo = ChatRepository(client)

        repo.createSession(profile = null)

        coVerify { client.call("session.create", match { !it.containsKey("profile") }) }
    }

    @Test fun createSession_returns_stored_id_instead_of_ephemeral_live_handle() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject {
            put("session_id", "live-1")
            put("stored_session_id", "stored-1")
            put("info", buildJsonObject { put("profile_name", "personal") })
        }

        val id = ChatRepository(client).createSession(profile = "personal").id

        assertEquals("stored-1", id)
    }

    @Test fun attach_image_uses_current_contract_and_returns_remote_reference() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject {
            put("path", "/tmp/image.png")
            put("width", 640)
            put("height", 480)
        }
        val attached = ChatRepository(client).attachImageBytes("live-1", "YWJj", "image/png")

        assertEquals("/tmp/image.png", attached.path)
        assertEquals(640, attached.width)
        coVerify {
            client.call("image.attach_bytes", match {
                it["content_base64"]?.jsonPrimitive?.content == "YWJj" && !it.containsKey("data") &&
                    // "abc" is no image signature: the hint would win over upstream's sniff, so none.
                    !it.containsKey("ext") && !it.containsKey("mime_type")
            })
        }
    }

    private fun b64(vararg bytes: Int) = java.util.Base64.getEncoder()
        .encodeToString(ByteArray(bytes.size) { bytes[it].toByte() } + ByteArray(16))

    /**
     * Upstream's `_sniff_image_ext` lets the `ext` hint WIN over its magic-byte sniff, and neither
     * version accepts `.heic`: the hint must say what the bytes are, and nothing when unsure.
     */
    @Test fun image_ext_comes_from_the_bytes_never_from_the_declared_type() {
        assertEquals("png", imageExtensionOf(b64(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("jpg", imageExtensionOf(b64(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("gif", imageExtensionOf(b64(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)))
        assertEquals("webp", imageExtensionOf(b64(0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x57, 0x45, 0x42, 0x50)))
        assertEquals("bmp", imageExtensionOf(b64(0x42, 0x4D)))
        assertEquals("tiff", imageExtensionOf(b64(0x49, 0x49, 0x2A, 0x00)))
        // HEIC ("....ftypheic"): not an extension upstream accepts, so no hint at all.
        assertEquals(null, imageExtensionOf(b64(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 0x68, 0x65, 0x69, 0x63)))
        assertEquals(null, imageExtensionOf("not base64 !!"))
    }

    @Test fun a_heic_upload_sends_no_ext_even_when_declared_heic() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("path", "/tmp/x.png") }
        val heic = b64(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 0x68, 0x65, 0x69, 0x63)
        ChatRepository(client).attachImageBytes("live-1", heic, "image/heic")
        coVerify { client.call("image.attach_bytes", match { !it.containsKey("ext") }) }
    }

    @Test fun a_jpeg_labelled_png_is_sent_as_what_the_bytes_are() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("path", "/tmp/x.jpg") }
        ChatRepository(client).attachImageBytes("live-1", b64(0xFF, 0xD8, 0xFF, 0xE0), "image/png")
        coVerify { client.call("image.attach_bytes", match { it["ext"]?.jsonPrimitive?.content == "jpg" }) }
    }

    @Test fun attach_pdf_uses_remote_bytes_contract() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("attached", true) }

        ChatRepository(client).attachPdfBytes("live-1", "JVBERg==", "report.pdf")

        coVerify {
            client.call("pdf.attach", match {
                it["content_base64"]?.jsonPrimitive?.content == "JVBERg==" &&
                    it["filename"]?.jsonPrimitive?.content == "report.pdf"
            })
        }
    }

    @Test fun attach_file_builds_data_url_and_returns_prompt_reference() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject {
            put("name", "notes.txt")
            put("path", "/tmp/notes.txt")
            put("ref_text", "@file:.hermes/notes.txt")
        }

        val attached = ChatRepository(client).attachFileBytes(
            "live-1", "YWJj", "text/plain", "notes.txt",
        )

        assertEquals("@file:.hermes/notes.txt", attached.refText)
        coVerify {
            client.call("file.attach", match {
                it["data_url"]?.jsonPrimitive?.content == "data:text/plain;base64,YWJj" &&
                    it["name"]?.jsonPrimitive?.content == "notes.txt"
            })
        }
    }

    @Test fun process_list_maps_running_process_and_output_tail() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call("process.list", any()) } returns buildJsonObject {
            put("processes", buildJsonArray {
                add(buildJsonObject {
                    put("session_id", "proc-1")
                    put("command", "python worker.py")
                    put("status", "running")
                    put("output_tail", "working")
                })
            })
        }
        val process = ChatRepository(client).listProcesses("live-1").single()

        assertEquals("proc-1", process.id)
        assertEquals(true, process.running)
        assertEquals("working", process.outputTail)
    }

    @Test fun subagent_list_uses_parent_handle_and_maps_live_roster() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call("subagent.list", any()) } returns buildJsonObject {
            put("subagents", buildJsonArray {
                add(buildJsonObject {
                    put("subagent_id", "child-1")
                    put("goal", "审计代码")
                    put("status", "running")
                    put("last_tool", "read_file")
                })
            })
        }

        val child = ChatRepository(client).listSubagents("parent-runtime").single()

        assertEquals("child-1", child.id)
        assertEquals("审计代码", child.goal)
        assertEquals("read_file", child.lastTool)
        coVerify { client.call("subagent.list", match {
            it["session_id"]?.jsonPrimitive?.content == "parent-runtime"
        }) }
    }

    // Hermes derives the agent's platform — and therefore its system-prompt capability block —
    // from the session's `source`. Sending nothing let Hermes fall back to its environment guess,
    // `tui`, whose prompt block claims there is no attachment channel and that MEDIA: tags are not
    // intercepted. Both are false for this app, and the agent obeyed the prompt: it withheld file
    // deliveries and printed local paths instead. The matching capability text lives in the Mac's
    // config under platform_hints.hermes_remote (docs/HERMES_CONTRACT.md).
    @Test fun createSession_identifies_this_client_to_hermes() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("session_id", "abc") }
        val repo = ChatRepository(client)

        repo.createSession()

        coVerify {
            client.call("session.create", match { it["source"]?.jsonPrimitive?.content == "hermes_remote" })
        }
    }

    // Resume carries it too: upstream resolves the runtime source from the resume params, so a
    // session stored before this shipped (source=tui) still gets this client's platform block.
    @Test fun resumeSession_identifies_this_client_to_hermes() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call(any(), any()) } returns buildJsonObject { put("session_id", "live-1"); put("info", buildJsonObject { put("profile_name", "acme") }) }
        val repo = ChatRepository(client)

        repo.resume("stored-1", profile = "acme")

        coVerify {
            client.call("session.resume", match {
                it["source"]?.jsonPrimitive?.content == "hermes_remote" &&
                    it["omit_messages"]?.jsonPrimitive?.content == "true" &&
                    !it.containsKey("inline_images")
            })
        }
    }

    @Test fun sessionAccess_is_read_only_and_parses_cross_process_ownership() = runTest {
        val client = mockk<HermesGatewayClient>(relaxed = true)
        coEvery { client.call("session.access", any()) } returns buildJsonObject {
            put("state", "owned_elsewhere")
            put("running", true)
            put("writable", false)
            put("owner_surface", "cli")
        }

        val access = ChatRepository(client).sessionAccess("stored-1", "acme", "live-1")

        assertEquals(SessionAccessState.OWNED_ELSEWHERE, access.state)
        assertEquals(true, access.running)
        assertFalse(access.writable ?: true)
        assertEquals("cli", access.ownerSurface)
        coVerify {
            client.call("session.access", match {
                it["session_id"]?.jsonPrimitive?.content == "stored-1" &&
                    it["profile"]?.jsonPrimitive?.content == "acme" &&
                    it["live_session_id"]?.jsonPrimitive?.content == "live-1"
            })
        }
    }
}

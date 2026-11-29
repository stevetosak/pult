package net.tosak.pult.bridge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PultErrorTest {
    private fun error(json: String) = PultError.from(Exception(json))

    @Test
    fun unpinnedKeepsTheKeyAsItCame() {
        val key = """{"algorithm":"ssh-ed25519","fingerprint":"SHA256:abcdef","groups":["abcd","ef"],"wire":"AAAAC3Nz"}"""
        val e = error("""{"code":"unpinned","message":"host key not confirmed yet","key":$key}""")
        e as PultError.Unpinned
        assertEquals("SHA256:abcdef", e.key.fingerprint)
        assertEquals(listOf("abcd", "ef"), e.key.groups)
        // The key goes back to PinHostKey with every field, the wire form too.
        assertEquals("AAAAC3Nz", e.rawKey["wire"].toString().trim('"'))
        assertEquals("""["abcd","ef"]""", e.rawKey["groups"].toString())
    }

    @Test
    fun hostKeyChangedCarriesBothKeys() {
        val e = error(
            """{"code":"hostKeyChanged","message":"changed",
               "key":{"algorithm":"ssh-ed25519","fingerprint":"SHA256:new","wire":""},
               "pinned":{"algorithm":"ssh-ed25519","fingerprint":"SHA256:old","wire":""}}""",
        )
        e as PultError.HostKeyChanged
        assertEquals("SHA256:new", e.shown.fingerprint)
        assertEquals("SHA256:old", e.pinned.fingerprint)
    }

    @Test
    fun eachCodeHasItsClass() {
        val cases = mapOf(
            "notConfirmed" to PultError.NotConfirmed::class,
            "wrongKind" to PultError.WrongKind::class,
            "connectionLost" to PultError.ConnectionLost::class,
            "stopped" to PultError.Stopped::class,
            "notFound" to PultError.NotFound::class,
            "invalid" to PultError.Invalid::class,
            "panic" to PultError.Panic::class,
            "internal" to PultError.Internal::class,
            "aCodeFromANewerCore" to PultError.Internal::class,
        )
        for ((code, cls) in cases) {
            val e = error("""{"code":"$code","message":"m"}""")
            assertTrue("$code gave ${e::class}", cls.isInstance(e))
            assertEquals("m", e.message)
        }
    }

    @Test
    fun eachConnectCodeHasItsReason() {
        for (reason in ConnectFault.entries) {
            val e = error("""{"code":"${reason.code}","message":"dial tcp: m"}""")
            assertEquals(reason, (e as PultError.ConnectFailed).reason)
            assertEquals("dial tcp: m", e.message)
        }
        assertEquals(
            listOf("unknownHost", "refused", "unreachable", "timeout", "loginRefused"),
            ConnectFault.entries.map { it.code },
        )
    }

    @Test
    fun stoppedKeepsTheExitCode() {
        val e = error("""{"code":"stopped","message":"stopped","exitCode":143}""") as PultError.Stopped
        assertEquals(143, e.exitCode)
        assertNull((error("""{"code":"stopped","message":"s"}""") as PultError.Stopped).exitCode)
    }

    @Test
    fun invalidCarriesTheFaultOfEachField() {
        val e = error(
            """{"code":"invalid","message":"hours: the value is above 12",
               "faults":[{"field":"hours","message":"the value is above 12"}]}""",
        ) as PultError.Invalid
        assertEquals(mapOf("hours" to "the value is above 12"), e.faults)
    }

    @Test
    fun textThatIsNotJsonIsInternal() {
        val e = PultError.from(Exception("java.lang.UnsatisfiedLinkError"))
        assertTrue(e is PultError.Internal)
        assertEquals("java.lang.UnsatisfiedLinkError", e.message)
    }
}

class ModelsTest {
    @Test
    fun actionsKeepTheRawActionAndTheConfirmedOne() {
        val text = """[
          {"action":{"id":"keep-awake","title":"Keep awake","run":"keep-awake --forever","x-new":1},
           "pin":"v1-new","state":"changed",
           "confirmed":{"id":"keep-awake","title":"Keep awake","run":"keep-awake"}},
          {"action":{"id":"unlock-vault","title":"Unlock","kind":"terminal","run":"rbw unlock",
                     "params":[{"name":"vault","type":"choice","options":["a","b"],"default":"a"}]},
           "pin":"v1-u","state":"new"}
        ]"""
        val actions = decodeActions(text)
        assertEquals(PinState.Changed, actions[0].state)
        assertEquals("keep-awake", actions[0].confirmed?.run)
        // An unknown field of a newer Core stays in what goes back unchanged.
        assertTrue(actions[0].raw.containsKey("x-new"))
        assertTrue(actions[1].action.isTerminal)
        assertEquals(listOf("a", "b"), actions[1].action.params[0].options)
        assertNull(actions[1].confirmed)
    }
}

class AwaitTest {
    @Test
    fun resultAndErrorsComeBack() = runBlocking {
        assertEquals("{}", awaitHandle({ "{}" }, {}))
        try {
            awaitHandle({ throw Exception("""{"code":"notFound","message":"machine not found"}""") }, {})
            fail("no error")
        } catch (e: PultError.NotFound) {
            assertEquals("machine not found", e.message)
        }
    }

    @Test
    fun cancellingTheCoroutineCancelsTheHandle() = runBlocking {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            awaitHandle(
                wait = {
                    started.countDown()
                    cancelled.await(5, TimeUnit.SECONDS)
                    ended.countDown()
                    throw Exception("""{"code":"stopped","message":"stopped"}""")
                },
                cancel = { cancelled.countDown() },
                executor = pool,
            )
        }
        assertTrue("the wait did not start", started.await(5, TimeUnit.SECONDS))
        waiting.cancel()
        assertTrue("the handle was not cancelled", cancelled.await(5, TimeUnit.SECONDS))
        // The wait itself ends too, so its thread is free again.
        assertTrue("the wait did not end", ended.await(5, TimeUnit.SECONDS))
        withTimeout(5000) { runCatching { waiting.await() } }
        pool.shutdown()
    }
}

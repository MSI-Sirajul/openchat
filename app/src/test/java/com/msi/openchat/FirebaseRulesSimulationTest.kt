package com.msi.openchat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * JVM-based Firebase Realtime Database Security Rules evaluator that parses
 * `/database.rules.json` and simulates Firebase RTDB's exact semantics:
 * - `.read` / `.write` cascade downward (parent allow overrides child deny)
 * - `.validate` checks run at the target path AND every ancestor node (AND-ed)
 * - `$wildcard` bindings, `auth`, `root`, `data`, `newData`, `query`
 * - String methods: `beginsWith`, `endsWith`, `length`, `isString`, `isBoolean`, `isNumber`, `exists`, `hasChildren`, `child`, `parent`, `val`
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseRulesSimulationTest {

    private lateinit var rulesRoot: JSONObject

    @Before
    fun setUp() {
        val file = listOf(
            File("database.rules.json"),
            File("../database.rules.json"),
            File("../../database.rules.json")
        ).firstOrNull { it.exists() && it.isFile }
            ?: error("database.rules.json not found")
        rulesRoot = JSONObject(file.readText()).getJSONObject("rules")
    }

    // -------------------------------------------------------------------------
    // Minimal RTDB DataSnapshot & Rule Expression Engine
    // -------------------------------------------------------------------------

    private data class SimSnapshot(val value: Any?, val path: List<String>, val rootHolder: () -> SimSnapshot) {
        fun exists(): Boolean = value != null
        fun rawVal(): Any? = if (value is Map<*, *>) value else value
        fun child(key: String): SimSnapshot {
            val parts = key.split("/").filter { it.isNotEmpty() }
            var cur = this
            for (p in parts) {
                val nextVal = (cur.value as? Map<*, *>)?.get(p)
                cur = SimSnapshot(nextVal, cur.path + p, rootHolder)
            }
            return cur
        }
        fun parent(): SimSnapshot {
            if (path.isEmpty()) return this
            var cur = rootHolder()
            for (seg in path.dropLast(1)) {
                cur = cur.child(seg)
            }
            return cur
        }
        fun hasChildren(keys: List<String>): Boolean {
            val map = value as? Map<*, *> ?: return false
            return keys.all { map[it] != null }
        }
        fun isString(): Boolean = value is String
        fun isBoolean(): Boolean = value is Boolean
        fun isNumber(): Boolean = value is Number
    }

    private class RuleExprEvaluator(
        private val authUid: String?,
        private val rootSnap: SimSnapshot,
        private val dataSnap: SimSnapshot,
        private val newDataSnap: SimSnapshot,
        private val queryOrderByChild: String?,
        private val queryEqualTo: String?,
        private val vars: Map<String, String>
    ) {
        private var pos = 0
        private var src = ""
        private var skipping = 0

        fun eval(expr: String): Any? {
            src = expr
            pos = 0
            val res = parseOr()
            skipWs()
            if (pos != src.length) {
                error("Unexpected trailing chars at $pos in '$expr': '${src.substring(pos)}'")
            }
            return res
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun match(token: String): Boolean {
            skipWs()
            if (src.startsWith(token, pos)) {
                pos += token.length
                return true
            }
            return false
        }

        private fun asBool(v: Any?): Boolean = when (v) {
            is Boolean -> v
            null -> false
            else -> error("Expected boolean, got $v in '$src'")
        }

        private fun parseOr(): Any? {
            var left = parseAnd()
            while (match("||")) {
                val r = if (skipping > 0) false else asBool(left)
                if (r || skipping > 0) {
                    skipping++
                    parseAnd()
                    skipping--
                    left = if (skipping > 0) false else true
                } else {
                    left = asBool(parseAnd())
                }
            }
            return left
        }

        private fun parseAnd(): Any? {
            var left = parseCompare()
            while (match("&&")) {
                val l = if (skipping > 0) false else asBool(left)
                if (!l || skipping > 0) {
                    skipping++
                    parseCompare()
                    skipping--
                    left = false
                } else {
                    left = asBool(parseCompare())
                }
            }
            return left
        }

        private fun parseCompare(): Any? {
            var left = parseAdd()
            skipWs()
            return when {
                match("==") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else valuesEqual(left, right)
                }
                match("!=") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else !valuesEqual(left, right)
                }
                match(">=") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else (left as Number).toDouble() >= (right as Number).toDouble()
                }
                match("<=") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else (left as Number).toDouble() <= (right as Number).toDouble()
                }
                match(">") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else (left as Number).toDouble() > (right as Number).toDouble()
                }
                match("<") -> {
                    val right = parseAdd()
                    if (skipping > 0) false else (left as Number).toDouble() < (right as Number).toDouble()
                }
                else -> left
            }
        }

        private fun valuesEqual(a: Any?, b: Any?): Boolean {
            if (a == null && b == null) return true
            if (a == null || b == null) return false
            if (a is Number && b is Number) return a.toDouble() == b.toDouble()
            return a == b
        }

        private fun parseAdd(): Any? {
            var left = parseUnary()
            while (match("+")) {
                val right = parseUnary()
                left = if (skipping > 0) {
                    null
                } else if (left is String || right is String) {
                    (left ?: "").toString() + (right ?: "").toString()
                } else {
                    (left as Number).toDouble() + (right as Number).toDouble()
                }
            }
            return left
        }

        private fun parseUnary(): Any? {
            if (match("!")) return !asBool(parseUnary())
            return parsePostfix()
        }

        private fun parsePostfix(): Any? {
            var cur = parsePrimary()
            while (match(".")) {
                val ident = parseIdent()
                if (match("(")) {
                    val args = mutableListOf<Any?>()
                    skipWs()
                    if (!match(")")) {
                        do {
                            args.add(parseOr())
                        } while (match(","))
                        if (!match(")")) error("Expected ')' in '$src'")
                    }
                    cur = callMethod(cur, ident, args)
                } else {
                    cur = readProp(cur, ident)
                }
            }
            return cur
        }

        private fun parsePrimary(): Any? {
            skipWs()
            if (match("(")) {
                val v = parseOr()
                if (!match(")")) error("Expected ')' in '$src'")
                return v
            }
            if (match("[")) {
                val items = mutableListOf<String>()
                skipWs()
                if (!match("]")) {
                    do {
                        items.add(parseOr().toString())
                    } while (match(","))
                    if (!match("]")) error("Expected ']' in '$src'")
                }
                return items
            }
            if (pos < src.length && (src[pos] == '\'' || src[pos] == '"')) {
                val q = src[pos++]
                val sb = StringBuilder()
                while (pos < src.length && src[pos] != q) {
                    sb.append(src[pos++])
                }
                if (pos >= src.length) error("Unterminated string in '$src'")
                pos++
                return sb.toString()
            }
            if (pos < src.length && (src[pos].isDigit() || (src[pos] == '-' && pos + 1 < src.length && src[pos + 1].isDigit()))) {
                val start = pos
                if (src[pos] == '-') pos++
                while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
                val numStr = src.substring(start, pos)
                return if (numStr.contains('.')) numStr.toDouble() else numStr.toLong()
            }
            val id = parseIdent()
            return when (id) {
                "true" -> true
                "false" -> false
                "null" -> null
                "auth" -> if (authUid != null) AuthObj(authUid) else null
                "root" -> rootSnap
                "data" -> dataSnap
                "newData" -> newDataSnap
                "query" -> QueryObj(queryOrderByChild, queryEqualTo)
                else -> if (id.startsWith("$")) {
                    vars[id] ?: error("Unbound variable $id in '$src'")
                } else {
                    error("Unknown identifier '$id' in '$src'")
                }
            }
        }

        private fun parseIdent(): String {
            skipWs()
            val start = pos
            if (pos < src.length && src[pos] == '$') pos++
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_')) pos++
            if (pos == start) error("Expected identifier at $pos in '$src'")
            return src.substring(start, pos)
        }

        private data class AuthObj(val uid: String)
        private data class QueryObj(val orderByChild: String?, val equalTo: String?)

        private fun readProp(target: Any?, prop: String): Any? {
            if (skipping > 0) return null
            return when (target) {
                is AuthObj -> when (prop) {
                    "uid" -> target.uid
                    else -> null
                }
                is QueryObj -> when (prop) {
                    "orderByChild" -> target.orderByChild
                    "equalTo" -> target.equalTo
                    else -> null
                }
                is String -> when (prop) {
                    "length" -> target.length.toLong()
                    else -> error("Unknown String prop '$prop'")
                }
                else -> error("Cannot read prop '$prop' on $target in '$src'")
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun callMethod(target: Any?, method: String, args: List<Any?>): Any? {
            if (skipping > 0) return null
            return when (target) {
                is SimSnapshot -> when (method) {
                    "exists" -> target.exists()
                    "val" -> target.rawVal()
                    "child" -> target.child(args[0].toString())
                    "parent" -> target.parent()
                    "hasChildren" -> target.hasChildren(args[0] as List<String>)
                    "isString" -> target.isString()
                    "isBoolean" -> target.isBoolean()
                    "isNumber" -> target.isNumber()
                    else -> error("Unknown SimSnapshot method '$method'")
                }
                is String -> when (method) {
                    "beginsWith" -> target.startsWith(args[0].toString())
                    "endsWith" -> target.endsWith(args[0].toString())
                    else -> error("Unknown String method '$method'")
                }
                else -> error("Cannot call '$method' on $target in '$src'")
            }
        }
    }

    private fun resolveRuleChain(path: List<String>): Pair<List<Pair<JSONObject, List<String>>>, Map<String, String>> {
        val chain = mutableListOf<Pair<JSONObject, List<String>>>()
        val vars = mutableMapOf<String, String>()
        var node = rulesRoot
        chain.add(node to emptyList())
        val walked = mutableListOf<String>()
        for (seg in path) {
            walked.add(seg)
            if (node.has(seg) && node.get(seg) is JSONObject) {
                node = node.getJSONObject(seg)
                chain.add(node to walked.toList())
            } else {
                val wildcardKey = node.keys().asSequence().firstOrNull { it.startsWith("$") }
                if (wildcardKey != null) {
                    vars[wildcardKey] = seg
                    node = node.getJSONObject(wildcardKey)
                    chain.add(node to walked.toList())
                } else {
                    break
                }
            }
        }
        return chain to vars
    }

    private fun evalRuleField(
        ruleNode: JSONObject,
        field: String,
        authUid: String?,
        rootSnap: SimSnapshot,
        dataSnap: SimSnapshot,
        newDataSnap: SimSnapshot,
        queryOrderByChild: String?,
        queryEqualTo: String?,
        vars: Map<String, String>
    ): Boolean? {
        if (!ruleNode.has(field)) return null
        val v = ruleNode.get(field)
        return when (v) {
            is Boolean -> v
            is String -> RuleExprEvaluator(authUid, rootSnap, dataSnap, newDataSnap, queryOrderByChild, queryEqualTo, vars)
                .eval(v) as Boolean
            else -> error("Invalid rule value for $field: $v")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyWriteToTree(base: Map<String, Any?>, path: List<String>, newValue: Any?): Map<String, Any?> {
        if (path.isEmpty()) return (newValue as? Map<String, Any?>) ?: emptyMap()
        val copy = LinkedHashMap<String, Any?>(base)
        val key = path[0]
        if (path.size == 1) {
            if (newValue == null) copy.remove(key) else copy[key] = newValue
        } else {
            val childMap = (copy[key] as? Map<String, Any?>) ?: emptyMap()
            val updated = applyWriteToTree(childMap, path.drop(1), newValue)
            if (updated.isEmpty()) copy.remove(key) else copy[key] = updated
        }
        return copy
    }

    private fun snapshotAt(tree: Map<String, Any?>, path: List<String>): SimSnapshot {
        lateinit var rootSnap: SimSnapshot
        rootSnap = SimSnapshot(tree, emptyList()) { rootSnap }
        var cur = rootSnap
        for (seg in path) cur = cur.child(seg)
        return cur
    }

    private fun canRead(
        db: Map<String, Any?>,
        pathStr: String,
        authUid: String?,
        queryOrderByChild: String? = null,
        queryEqualTo: String? = null
    ): Boolean {
        val path = pathStr.split("/").filter { it.isNotEmpty() }
        val (chain, vars) = resolveRuleChain(path)
        for ((ruleNode, nodePath) in chain) {
            val d = snapshotAt(db, nodePath)
            val allowed = evalRuleField(ruleNode, ".read", authUid, snapshotAt(db, emptyList()), d, d, queryOrderByChild, queryEqualTo, vars)
            if (allowed == true) return true
        }
        return false
    }

    private fun canWrite(
        db: Map<String, Any?>,
        pathStr: String,
        authUid: String?,
        newValue: Any?
    ): Boolean {
        val path = pathStr.split("/").filter { it.isNotEmpty() }
        val (chain, vars) = resolveRuleChain(path)
        val newDb = applyWriteToTree(db, path, newValue)

        // 1. At least one ancestor or target `.write` must evaluate to true
        var writeAllowed = false
        for ((ruleNode, nodePath) in chain) {
            val oldSnap = snapshotAt(db, nodePath)
            val newSnap = snapshotAt(newDb, nodePath)
            val allowed = evalRuleField(ruleNode, ".write", authUid, snapshotAt(db, emptyList()), oldSnap, newSnap, null, null, vars)
            if (allowed == true) {
                writeAllowed = true
                break
            }
        }
        if (!writeAllowed) return false

        // 2. EVERY `.validate` along the chain must evaluate to true (AND semantics)
        if (newValue != null || path.isNotEmpty()) {
            for ((ruleNode, nodePath) in chain) {
                val oldSnap = snapshotAt(db, nodePath)
                val newSnap = snapshotAt(newDb, nodePath)
                val valid = evalRuleField(ruleNode, ".validate", authUid, snapshotAt(db, emptyList()), oldSnap, newSnap, null, null, vars)
                if (valid == false) return false
            }
        }
        return true
    }

    // -------------------------------------------------------------------------
    // Comprehensive Seed Data
    // -------------------------------------------------------------------------

    private fun seedDb(): Map<String, Any?> = mapOf(
        "users" to mapOf(
            "alice" to mapOf("id" to "alice", "username" to "alice", "email" to "alice@openchat.app"),
            "bob" to mapOf(
                "id" to "bob",
                "username" to "bob",
                "email" to "bob@openchat.app",
                "incomingAudioCall" to mapOf("call_id" to "aud_1", "caller_id" to "alice", "call_type" to "audio")
            )
        ),
        "usernames" to mapOf("alice" to "alice"),
        "phone_numbers" to mapOf("p_8801712345678" to "alice"),
        "login_lookup" to mapOf(
            "uname_alice" to mapOf("uid" to "alice", "email" to "alice@openchat.app")
        ),
        "emails" to mapOf("alice_openchat_app" to "alice"),
        "friends" to mapOf(
            "alice" to mapOf("bob" to true),
            "bob" to mapOf("alice" to true)
        ),
        "friend_requests" to mapOf(
            "alice" to mapOf(
                "req_1" to mapOf("id" to "req_1", "sender_id" to "charlie", "receiver_id" to "alice", "status" to "pending")
            ),
            "charlie" to mapOf(
                "req_1" to mapOf("id" to "req_1", "sender_id" to "charlie", "receiver_id" to "alice", "status" to "pending")
            )
        ),
        "conversations" to mapOf(
            "alice" to mapOf(
                "bob" to mapOf(
                    "id" to "direct_alice_bob",
                    "cleared_at_ms" to 1000L,
                    "last_message_sender_id" to "bob",
                    "unread_count" to 0
                )
            )
        ),
        "messages" to mapOf(
            "direct_alice_bob" to mapOf(
                "msg_1" to mapOf(
                    "id" to "msg_1",
                    "conversation_id" to "direct_alice_bob",
                    "sender_id" to "alice",
                    "type" to "text",
                    "content" to "Hi Bob",
                    "status" to "sent",
                    "server_timestamp" to 2000L
                ),
                "msg_read" to mapOf(
                    "id" to "msg_read",
                    "conversation_id" to "direct_alice_bob",
                    "sender_id" to "alice",
                    "type" to "text",
                    "content" to "Already read",
                    "status" to "read",
                    "server_timestamp" to 3000L
                )
            )
        ),
        "audioCalls" to mapOf(
            "aud_1" to mapOf(
                "id" to "aud_1",
                "caller_id" to "alice",
                "receiver_id" to "bob",
                "call_type" to "audio",
                "status" to "calling"
            )
        ),
        "videoCalls" to mapOf(
            "vid_1" to mapOf(
                "id" to "vid_1",
                "caller_id" to "alice",
                "receiver_id" to "bob",
                "call_type" to "video",
                "status" to "calling"
            )
        ),
        "calls" to mapOf(
            "leg_1" to mapOf(
                "caller_id" to "alice",
                "receiver_id" to "bob",
                "status" to "calling"
            )
        )
    )

    // -------------------------------------------------------------------------
    // Full Security Rules Matrix Tests
    // -------------------------------------------------------------------------

    @Test
    fun `root denies unauthenticated and authenticated read and write`() {
        val db = seedDb()
        assertFalse(canRead(db, "/", null))
        assertFalse(canRead(db, "/", "alice"))
        assertFalse(canWrite(db, "/", null, mapOf("hack" to true)))
        assertFalse(canWrite(db, "/", "alice", mapOf("hack" to true)))
    }

    @Test
    fun `users and incoming calls enforce owner and caller boundaries`() {
        val db = seedDb()
        assertFalse(canRead(db, "/users", null))
        assertTrue(canRead(db, "/users", "alice"))
        assertTrue(canWrite(db, "/users/alice/online_status", "alice", "online"))
        assertFalse(canWrite(db, "/users/alice/online_status", "bob", "offline"))
        assertFalse(canWrite(db, "/users/alice/id", "alice", "bob")) // id must match $userId

        // Caller rings receiver (new incoming video call)
        val vidCallPayload = mapOf("call_id" to "vid_2", "caller_id" to "alice", "call_type" to "video")
        assertTrue(canWrite(db, "/users/charlie/incomingVideoCall", "alice", vidCallPayload))
        assertFalse(canWrite(db, "/users/charlie/incomingVideoCall", null, vidCallPayload))
        // Stranger cannot hijack Alice's active incomingAudioCall on Bob
        val spoofPayload = mapOf("call_id" to "aud_9", "caller_id" to "eve", "call_type" to "audio")
        assertFalse(canWrite(db, "/users/bob/incomingAudioCall", "eve", spoofPayload))
        // Receiver and original caller can clear incomingAudioCall; stranger cannot
        assertTrue(canWrite(db, "/users/bob/incomingAudioCall", "bob", null))
        assertTrue(canWrite(db, "/users/bob/incomingAudioCall", "alice", null))
        assertFalse(canWrite(db, "/users/bob/incomingAudioCall", "eve", null))
    }

    @Test
    fun `lookup indexes allow point reads only and enforce ownership on writes`() {
        val db = seedDb()
        assertFalse(canRead(db, "/usernames", null))
        assertFalse(canRead(db, "/phone_numbers", null))
        assertFalse(canRead(db, "/login_lookup", null))
        assertTrue(canRead(db, "/usernames/alice", null))
        assertTrue(canRead(db, "/login_lookup/uname_alice", null))
        assertFalse(canWrite(db, "/usernames/alice", "bob", "bob"))
        assertTrue(canWrite(db, "/usernames/alice", "alice", null))
        assertTrue(canWrite(db, "/usernames/bob", "bob", "bob"))
        assertFalse(canWrite(db, "/login_lookup/uname_alice", "eve", mapOf("uid" to "eve", "email" to "e@x.com")))
        assertTrue(canRead(db, "/emails/alice_openchat_app", "alice"))
        assertFalse(canRead(db, "/emails/alice_openchat_app", "bob"))
        assertFalse(canRead(db, "/emails/alice_openchat_app", null))
    }

    @Test
    fun `audio video and legacy calls plus signaling enforce caller and receiver permissions`() {
        val db = seedDb()

        // Unauthenticated denied everywhere
        assertFalse(canRead(db, "/audioCalls/aud_1", null))
        assertFalse(canRead(db, "/videoCalls/vid_1", null))
        assertFalse(canRead(db, "/audioCallSignaling/aud_1", null))

        // Query-scoped reads
        assertTrue(canRead(db, "/audioCalls", "alice", queryOrderByChild = "caller_id", queryEqualTo = "alice"))
        assertTrue(canRead(db, "/audioCalls", "bob", queryOrderByChild = "receiver_id", queryEqualTo = "bob"))
        assertFalse(canRead(db, "/audioCalls", "eve", queryOrderByChild = "caller_id", queryEqualTo = "alice"))
        assertFalse(canRead(db, "/audioCalls", "alice")) // unfiltered list read denied

        // Create new audio call: caller allowed, self-call denied, wrong call_type denied
        val newAud = mapOf("id" to "aud_2", "caller_id" to "alice", "receiver_id" to "bob", "call_type" to "audio", "status" to "calling")
        assertTrue(canWrite(db, "/audioCalls/aud_2", "alice", newAud))
        assertFalse(canWrite(db, "/audioCalls/aud_2", "alice", newAud + ("receiver_id" to "alice")))
        assertFalse(canWrite(db, "/audioCalls/aud_2", "alice", newAud + ("call_type" to "video")))

        // Existing call updates: caller & receiver allowed, stranger denied, participant immutability enforced
        assertTrue(canWrite(db, "/audioCalls/aud_1/status", "bob", "ringing"))
        assertTrue(canWrite(db, "/audioCalls/aud_1/status", "alice", "ended"))
        assertFalse(canWrite(db, "/audioCalls/aud_1/status", "eve", "ended"))
        assertFalse(canWrite(db, "/audioCalls/aud_1/caller_id", "bob", "bob"))

        // Signaling: caller & receiver allowed; stranger, self-addressed, spoofed sender, wrong call_id denied
        assertTrue(canRead(db, "/audioCallSignaling/aud_1", "alice"))
        assertTrue(canRead(db, "/audioCallSignaling/aud_1", "bob"))
        assertFalse(canRead(db, "/audioCallSignaling/aud_1", "eve"))

        val validOffer = mapOf("call_id" to "aud_1", "sender_id" to "alice", "receiver_id" to "bob", "type" to "offer", "payload" to "sdp")
        val validAnswer = mapOf("call_id" to "aud_1", "sender_id" to "bob", "receiver_id" to "alice", "type" to "answer", "payload" to "sdp")
        assertTrue(canWrite(db, "/audioCallSignaling/aud_1/s1", "alice", validOffer))
        assertTrue(canWrite(db, "/audioCallSignaling/aud_1/s2", "bob", validAnswer))
        assertFalse(canWrite(db, "/audioCallSignaling/aud_1/s3", "eve", validOffer))
        assertFalse(canWrite(db, "/audioCallSignaling/aud_1/s3", "alice", validOffer + ("sender_id" to "bob")))
        assertFalse(canWrite(db, "/audioCallSignaling/aud_1/s3", "alice", validOffer + ("receiver_id" to "eve")))
        assertFalse(canWrite(db, "/audioCallSignaling/aud_1/s3", "alice", validOffer + ("call_id" to "aud_999")))

        // Video signaling matches identically
        val validVidOffer = mapOf("call_id" to "vid_1", "sender_id" to "alice", "receiver_id" to "bob", "type" to "offer", "payload" to "sdp")
        assertTrue(canWrite(db, "/videoCallSignaling/vid_1/v1", "alice", validVidOffer))
        assertFalse(canWrite(db, "/videoCallSignaling/vid_1/v1", "eve", validVidOffer))

        // Legacy calls
        assertTrue(canRead(db, "/calls/leg_1", "bob"))
        assertFalse(canRead(db, "/calls/leg_1", "eve"))
    }

    @Test
    fun `friends friend_requests and conversations protect boundaries`() {
        val db = seedDb()

        // Friends
        assertTrue(canRead(db, "/friends/alice", "alice"))
        assertFalse(canRead(db, "/friends/alice", "bob"))
        assertFalse(canRead(db, "/friends/alice", null))
        assertTrue(canWrite(db, "/friends/alice/charlie", "alice", true))
        assertFalse(canWrite(db, "/friends/alice/alice", "alice", true)) // no self-friend
        assertFalse(canWrite(db, "/friends/alice/charlie", "alice", "not_bool"))
        assertFalse(canWrite(db, "/friends/alice/charlie", "eve", true))

        // Friend requests
        assertTrue(canRead(db, "/friend_requests/alice", "alice"))
        assertFalse(canRead(db, "/friend_requests/alice", "bob"))
        assertFalse(canRead(db, "/friend_requests/alice", "charlie"))

        val validReq = mapOf("id" to "req_2", "sender_id" to "bob", "receiver_id" to "charlie", "status" to "pending")
        assertTrue(canWrite(db, "/friend_requests/charlie/req_2", "bob", validReq))
        assertFalse(canWrite(db, "/friend_requests/charlie/req_2", "bob", validReq + ("status" to "accepted")))
        assertFalse(canWrite(db, "/friend_requests/charlie/req_2", "bob", validReq + ("receiver_id" to "alice")))
        assertTrue(canWrite(db, "/friend_requests/charlie/req_1/status", "alice", "accepted"))
        assertTrue(canWrite(db, "/friend_requests/charlie/req_1/status", "alice", "declined"))
        assertTrue(canWrite(db, "/friend_requests/alice/req_1", "charlie", null)) // sender cancels

        // Conversations: peer cannot wipe cleared_at_ms watermark or impersonate sender
        assertTrue(canRead(db, "/conversations/alice", "alice"))
        assertFalse(canRead(db, "/conversations/alice", "bob"))
        assertTrue(canWrite(db, "/conversations/alice/bob/last_message_sender_id", "bob", "bob"))
        assertTrue(canWrite(db, "/conversations/alice/bob/unread_count", "bob", 1))
        assertFalse(canWrite(db, "/conversations/alice/bob/unread_count", "bob", -5))
        assertFalse(canWrite(db, "/conversations/alice/bob/cleared_at_ms", "bob", 0L))
        assertFalse(canWrite(db, "/conversations/alice/bob", "eve", mapOf("id" to "x")))
    }

    @Test
    fun `messages status reactions pins typing notifications media and chat states are strictly enforced`() {
        val db = seedDb()
        val conv = "direct_alice_bob"

        // Messages
        assertFalse(canRead(db, "/messages/$conv", null))
        assertTrue(canRead(db, "/messages/$conv", "alice"))
        assertTrue(canRead(db, "/messages/$conv", "bob"))
        assertFalse(canRead(db, "/messages/$conv", "eve"))

        val newMsg = mapOf("id" to "msg_2", "conversation_id" to conv, "sender_id" to "bob", "type" to "text", "content" to "Hey")
        assertTrue(canWrite(db, "/messages/$conv/msg_2", "bob", newMsg))
        assertFalse(canWrite(db, "/messages/$conv/msg_2", "bob", newMsg + ("sender_id" to "alice")))
        assertFalse(canWrite(db, "/messages/$conv/msg_2", "bob", newMsg + ("conversation_id" to "other_conv")))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/content", "bob", "tampered"))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/content", "alice", "Edited"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/deleted_by", "alice", "bob"))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/deleted_by", "alice", "alice"))

        // Status monotonic receipts
        assertTrue(canWrite(db, "/messages/$conv/msg_1/status", "bob", "delivered"))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/status", "bob", "read"))
        assertFalse(canWrite(db, "/messages/$conv/msg_read/status", "bob", "delivered"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/status", "eve", "read"))

        // Reactions: user can toggle own reaction only
        assertTrue(canWrite(db, "/messages/$conv/msg_1/reactions/rx_heart/bob", "bob", true))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/reactions/rx_heart/alice", "bob", true))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/reactions/rx_heart/eve", "eve", true))

        // Atomic single-reaction-per-user slot (user_reactions/$uid)
        assertTrue(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", "❤️"))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", "🔥"))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", null))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/alice", "bob", "🔥"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/eve", "eve", "🔥"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", null, "🔥"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", ""))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", true))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/user_reactions/bob", "bob", "x".repeat(129)))

        // Pinned messages
        assertTrue(canWrite(db, "/messages/$conv/msg_1/is_pinned", "bob", true))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/pinned_by", "bob", "bob"))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/pinned_by", "bob", "alice"))
        val pinDoc = mapOf("message_id" to "msg_1", "pinned_by" to "bob", "pinned_at_ms" to 5000L)
        assertTrue(canWrite(db, "/pinned_messages/$conv/msg_1", "bob", pinDoc))
        assertFalse(canWrite(db, "/pinned_messages/$conv/msg_1", "bob", pinDoc + ("pinned_by" to "alice")))
        assertFalse(canWrite(db, "/pinned_messages/$conv/msg_1", "eve", pinDoc))

        // Typing
        assertTrue(canWrite(db, "/typing/$conv/alice", "alice", true))
        assertFalse(canWrite(db, "/typing/$conv/alice", "bob", true))
        assertFalse(canWrite(db, "/typing/$conv/alice", "alice", "typing"))

        // Notifications
        assertTrue(canRead(db, "/notifications/alice", "alice"))
        assertFalse(canRead(db, "/notifications/alice", "bob"))
        assertFalse(canRead(db, "/notifications/alice", null))
        val friendReqNotif = mapOf("type" to "friend_request", "sender_id" to "bob", "timestamp" to 12345L)
        val systemNotif = mapOf("type" to "security_alert", "sender_id" to "bob", "timestamp" to 12345L)
        assertTrue(canWrite(db, "/notifications/alice/n1", "bob", friendReqNotif))
        assertFalse(canWrite(db, "/notifications/alice/n2", "bob", systemNotif))
        assertFalse(canWrite(db, "/notifications/alice/n3", "bob", friendReqNotif + ("sender_id" to "eve")))

        // Incoming call, cancel, and message notifications with priority & anti-spoofing
        val incomingAudioNotif = mapOf(
            "type" to "incoming_audio_call",
            "caller_id" to "bob",
            "sender_id" to "bob",
            "call_id" to "audio_call_42",
            "call_type" to "audio",
            "priority" to "high",
            "event_id" to "evt_audio_42",
            "timestamp" to 12346L
        )
        assertTrue(canWrite(db, "/notifications/alice/n_audio", "bob", incomingAudioNotif))
        // Missing call_id for incoming call must be denied
        assertFalse(canWrite(db, "/notifications/alice/n_audio_nocall", "bob", incomingAudioNotif - "call_id"))
        // Spoofed caller_id must be denied
        assertFalse(canWrite(db, "/notifications/alice/n_audio_spoof", "bob", incomingAudioNotif + ("caller_id" to "eve")))
        // Invalid priority must be denied
        assertFalse(canWrite(db, "/notifications/alice/n_audio_prio", "bob", incomingAudioNotif + ("priority" to "urgent")))

        val incomingVideoNotif = mapOf(
            "type" to "incoming_video_call",
            "caller_id" to "bob",
            "call_id" to "video_call_99",
            "call_type" to "video",
            "priority" to "high",
            "timestamp" to 12347L
        )
        assertTrue(canWrite(db, "/notifications/alice/n_video", "bob", incomingVideoNotif))

        val cancelNotif = mapOf(
            "type" to "call_cancelled",
            "caller_id" to "bob",
            "call_id" to "audio_call_42",
            "priority" to "high",
            "timestamp" to 12348L
        )
        assertTrue(canWrite(db, "/notifications/alice/n_cancel", "bob", cancelNotif))

        val newMsgNotif = mapOf(
            "type" to "new_message",
            "sender_id" to "bob",
            "priority" to "normal",
            "event_id" to "evt_msg_1",
            "timestamp" to 12349L
        )
        assertTrue(canWrite(db, "/notifications/alice/n_msg", "bob", newMsgNotif))
        val groupMsgNotif = mapOf(
            "type" to "group_message",
            "sender_id" to "bob",
            "priority" to "normal",
            "timestamp" to 12350L
        )
        assertTrue(canWrite(db, "/notifications/alice/n_grp", "bob", groupMsgNotif))

        // Legacy /users/$uid/fcm_token must deny non-null writes (deletion allowed for migration)
        assertFalse(canWrite(db, "/users/alice/fcm_token", "alice", "token_abc_123"))
        assertTrue(canWrite(db, "/users/alice/fcm_token", "alice", null))
        assertFalse(canWrite(db, "/users/alice/fcm_token_updated_at", "alice", 1700000000000L))

        // Owner-only /user_fcm_tokens/$userId
        assertTrue(canRead(db, "/user_fcm_tokens/alice", "alice"))
        assertFalse(canRead(db, "/user_fcm_tokens/alice", "bob"))
        assertFalse(canRead(db, "/user_fcm_tokens/alice", null))
        assertTrue(canWrite(db, "/user_fcm_tokens/alice/fcm_token", "alice", "token_abc_123"))
        assertFalse(canWrite(db, "/user_fcm_tokens/alice/fcm_token", "bob", "token_abc_123"))
        assertFalse(canWrite(db, "/user_fcm_tokens/alice/fcm_token", "alice", ""))
        assertFalse(canWrite(db, "/user_fcm_tokens/alice/fcm_token", "alice", 12345))
        assertTrue(canWrite(db, "/user_fcm_tokens/alice/fcm_token_updated_at", "alice", 1700000000000L))
        assertFalse(canWrite(db, "/user_fcm_tokens/alice/fcm_token_updated_at", "bob", 1700000000000L))

        // Disappearing messages validation on /conversations and /messages
        assertTrue(canWrite(db, "/conversations/alice/bob/disappearing_timer_seconds", "alice", 86400L))
        assertTrue(canWrite(db, "/conversations/alice/bob/disappearing_timer_seconds", "alice", 0L))
        assertFalse(canWrite(db, "/conversations/alice/bob/disappearing_timer_seconds", "alice", 999L))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/expires_at_ms", "alice", 1700086400000L))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/expires_at_ms", "alice", -1L))
        assertTrue(canWrite(db, "/messages/$conv/msg_1/disappearing_timer_seconds", "alice", 604800L))
        assertFalse(canWrite(db, "/messages/$conv/msg_1/disappearing_timer_seconds", "alice", 123L))

        // Media metadata, conversation_media, user_chat_states
        assertTrue(canRead(db, "/media_metadata/alice", "alice"))
        assertFalse(canRead(db, "/media_metadata/alice", "bob"))
        assertFalse(canRead(db, "/media_metadata/alice", null))
        assertTrue(canRead(db, "/conversation_media/$conv", "alice"))
        assertFalse(canRead(db, "/conversation_media/$conv", "eve"))
        assertTrue(canRead(db, "/user_chat_states/alice", "alice"))
        assertFalse(canRead(db, "/user_chat_states/alice", "bob"))
    }
}

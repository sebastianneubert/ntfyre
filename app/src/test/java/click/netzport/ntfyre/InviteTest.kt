package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteTest {
    private val own = Topic("https://ntfy.example.org", "disk", 0, 0, since = 0)
    private val state = State(topics = listOf(own))

    private fun State.after(text: String, id: String = "a") = invited(own.id, id, 100, text)
    private val State.invite get() = topics.single().invite

    @Test fun onlyAQuietTaggedMessageIsAnInvitation() {
        assertEquals(true, isInvite(1, listOf(INVITE_TAG)))
        assertEquals(false, isInvite(3, listOf(INVITE_TAG)))
        assertEquals(false, isInvite(1, listOf("heartbeat")))
    }

    @Test fun whatIsSharedIsOfferedToTheOthers() {
        listOf("https://ntfy.example.org", PUBLIC_SERVER).forEach { server ->
            val next = state.after(inviteText(server, "disk-ack"))
            assertEquals("$server/disk-ack", next.invite)
            assertEquals(server to "disk-ack", next.offered(next.topics.single(), next.invite))
        }
    }

    @Test fun itRaisesNoAlertAndCountsNowhere() {
        val next = state.after(inviteText(PUBLIC_SERVER, "disk-ack"))
        assertEquals(emptyList<Alert>(), next.alerts)
        assertEquals(emptyList<Event>(), next.history)
        assertEquals(100L, next.topics.single().since)
    }

    @Test fun otherServersAndNonsenseAreRejected() {
        listOf(
            inviteText("https://evil.example.com", "disk-ack"),
            inviteText("http://ntfy.sh", "disk-ack"),
            inviteText("https://ntfy.sh@evil.example.com", "disk-ack"),
            inviteText(PUBLIC_SERVER, "not a topic!"),
            "join ntfy.sh/disk-ack",
            "",
        ).forEach { assertEquals(it, "", state.after(it).invite) }
    }

    @Test fun aSubscribedTopicAndTheChannelInUseAreNotOffered() {
        assertEquals("", state.after(inviteText(own.server, own.name)).invite)
        val joined = State(topics = listOf(own.joined(PUBLIC_SERVER, "disk-ack", 1)))
        assertEquals("", joined.after(inviteText(PUBLIC_SERVER, "disk-ack")).invite)
        assertNull(joined.offered(joined.topics.single(), "$PUBLIC_SERVER/disk-ack"))
    }

    @Test fun anAnsweredInvitationDoesNotComeBack() {
        val text = inviteText(PUBLIC_SERVER, "disk-ack")
        val refused = state.after(text).let { s -> s.copy(topics = s.topics.map { it.copy(invite = "") }) }
        assertEquals("", refused.after(text).invite)
    }

    @Test fun joiningEntersTheChannelAndAnswersTheInvitation() {
        val asked = own.copy(invite = "$PUBLIC_SERVER/disk-ack")
        val there = asked.joined(PUBLIC_SERVER, "disk-ack", 5)
        assertEquals(listOf(PUBLIC_SERVER, "disk-ack", ""), listOf(there.ackServer, there.ackTopic, there.invite))
        assertEquals("", asked.joined(own.server, "disk-ack", 5).ackServer)
    }
}

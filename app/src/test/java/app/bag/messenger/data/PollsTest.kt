package app.bag.messenger.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PollsTest {
    private fun options(n:Int)=List(n){Polls.DraftOption("Answer ${it+1}")}
    private fun create(config:Polls.Config=Polls.Config(),n:Int=6)=
        Polls.create("Question","Description",options(n),config,null,1000L)!!

    @Test fun creationBoundsAndOriginalOrder() {
        val c=Polls.Config(names=true,shuffle=true,correct=1,deadline=3000)
        val o=Polls.create(" Q ","desc",listOf(Polls.DraftOption("Second","YWJj"),Polls.DraftOption("First")),c,"YWJj",1000)!!
        assertEquals("Q",o.optString("q"));assertEquals("desc",o.optString("desc"))
        assertEquals(listOf("Second","First"),Polls.options(o).map{it.label})
        assertEquals("YWJj",Polls.options(o)[0].photo)
        assertEquals(c,Polls.cfg(o))
        assertNull(Polls.create("Q","",options(13),c,null,1000))
        assertNull(Polls.create("Q","",listOf(Polls.DraftOption("same"),Polls.DraftOption(" Same ")),c,null,1000))
        assertNull(Polls.create("Q","",options(2),c.copy(deadline=1000),null,1000))
        assertNull(Polls.photo("=".repeat(Polls.MAX_PHOTO_BASE64+4)))
    }

    @Test fun multipleAndRevisionReplay() {
        val o=create(Polls.Config(names=true,multiple=true))
        assertTrue(Polls.applyBallot(o,"a",setOf("o_0","o_2"),1500,"a"))
        assertEquals(setOf("o_0","o_2"),Polls.ballot(o,"a"))
        assertFalse(Polls.applyBallot(o,"a",setOf("o_0"),1200,"old"))
        assertFalse(Polls.applyBallot(o,"a",setOf("o_0","o_2"),1500,"a"))
        assertTrue(Polls.applyBallot(o,"a",setOf("o_3"),2000,"b"))
        assertTrue(Polls.applyBallot(o,"b",setOf("o_3"),2000,"c"))
        assertEquals(mapOf("a" to setOf("o_3"),"b" to setOf("o_3")),Polls.results(o))
        assertTrue(Polls.applyBallot(o,"a",emptySet(),2100,"d"))
        assertEquals(setOf("b"),Polls.results(o).keys)
    }

    @Test fun lockedAndTimedPollConvergesUnderReplay() {
        val cfg=Polls.Config(changing=false,deadline=5000)
        val a=create(cfg);val b=create(cfg)
        assertTrue(Polls.applyBallot(a,"v",setOf("o_2"),2010,"c"))
        assertTrue(Polls.applyBallot(a,"v",setOf("o_0"),2000,"b"))
        assertTrue(Polls.applyBallot(b,"v",setOf("o_0"),2000,"b"))
        assertFalse(Polls.applyBallot(b,"v",setOf("o_2"),2010,"c"))
        assertFalse(Polls.applyBallot(a,"v",emptySet(),1500,"remove"))
        assertEquals(Polls.results(a),Polls.results(b))
        assertFalse(Polls.applyBallot(a,"late",setOf("o_1"),5000,"late"))
        assertTrue(Polls.closed(a,5000)); assertFalse(Polls.closed(a,4999))
    }

    @Test fun shuffledPerParticipantStableAndCorrectIdPreserved() {
        val o=create(Polls.Config(shuffle=true,correct=3))
        val a=Polls.displayOptions(o,"message","alice").map{it.id}
        val b=Polls.displayOptions(o,"message","bob").map{it.id}
        assertEquals(a,Polls.displayOptions(o,"message","alice").map{it.id})
        assertEquals(Polls.options(o).map{it.id}.toSet(),a.toSet())
        assertNotEquals(a,b)
        assertEquals(3,Polls.cfg(o).correct)
    }

    @Test fun proposalsBoundedConvergeAndSupportVoteBeforeOption() {
        val c=Polls.Config(adding=true,multiple=true)
        val a=create(c,10); val b=create(c,10)
        val first="n_00000000-0000-0000-0000-000000000001"
        val second="n_00000000-0000-0000-0000-000000000002"
        val third="n_00000000-0000-0000-0000-000000000003"
        assertTrue(Polls.applyBallot(a,"v",setOf(first),1500,"op"))
        assertTrue(Polls.ballot(a,"v").isEmpty())
        assertTrue(Polls.applyProposal(a,"p",third,"Third",1700))
        assertTrue(Polls.applyProposal(a,"p",second,"Second",1600))
        assertTrue(Polls.applyProposal(a,"p",first,"First",1400))
        assertTrue(Polls.applyProposal(b,"p",first,"First",1400))
        assertTrue(Polls.applyProposal(b,"p",second,"Second",1600))
        assertTrue(Polls.applyProposal(b,"p",third,"Third",1700))
        assertFalse(Polls.applyProposal(b,"p",first,"duplicate id",1400))
        assertEquals(Polls.options(a),Polls.options(b))
        assertEquals(12,Polls.options(a).size)
        assertEquals(setOf(first),Polls.ballot(a,"v"))
        assertFalse(Polls.applyProposal(create(),"p",first,"not allowed",1500))
    }

    @Test fun legacyPollAndNewOptionsCompatibility() {
        val old=JSONObject().put("q","Old").put("opts",JSONArray(listOf("Yes","No")))
            .put("votes",JSONObject().put("alice",1))
        assertEquals(setOf("o_1"),Polls.ballot(old,"alice"))
        assertTrue(Polls.applyLegacy(old,"alice",0,2000,"op"))
        assertEquals(setOf("o_0"),Polls.ballot(old,"alice"))
        assertFalse(Polls.applyLegacy(old,"alice",2,2000,"op"))
        val ext=create(Polls.Config(multiple=true,changing=false))
        assertTrue(Polls.applyLegacy(ext,"oldclient",1,2000,"op"))
        assertFalse(Polls.applyLegacy(ext,"oldclient",2,3000,"next"))
        assertEquals(setOf("o_1"),Polls.ballot(ext,"oldclient"))
        Polls.reset(ext);assertTrue(Polls.results(ext).isEmpty())
    }
}

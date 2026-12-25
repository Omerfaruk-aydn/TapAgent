package app.tapagent.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCommandCodecTest {
    @Test fun roundTripsCommands() {
        val commands = listOf(
            CustomCommand("c1", "işe git", CustomAction.OPEN_APP, "Haritalar"),
            CustomCommand("c2", "müzik", CustomAction.OPEN_URL, "https://music.example")
        )
        assertEquals(commands, CustomCommandCodec.decode(CustomCommandCodec.encode(commands)))
    }

    @Test fun decodeToleratesGarbage() {
        assertTrue(CustomCommandCodec.decode(null).isEmpty())
        assertTrue(CustomCommandCodec.decode("bozuk").isEmpty())
        assertTrue(CustomCommandCodec.decode("""[{"phrase":"","action":"open_app","target":"x"}]""").isEmpty())
        assertTrue(CustomCommandCodec.decode("""[{"phrase":"a","action":"bilinmeyen","target":"x"}]""").isEmpty())
    }
}

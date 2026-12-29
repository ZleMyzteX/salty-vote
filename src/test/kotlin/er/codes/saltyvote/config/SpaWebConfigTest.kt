package er.codes.saltyvote.config

import er.codes.saltyvote.vote.VoteTestSupport
import org.springframework.test.web.servlet.get
import kotlin.test.Test

class SpaWebConfigTest : VoteTestSupport() {
    @Test
    fun `files with a hash in their name are cached`() {
        mockMvc.get("/_app/immutable/test.AbC123.js").andExpect {
            status { isOk() }
            header { string("Cache-Control", "max-age=31536000, private, immutable") }
        }
    }

    @Test
    fun `a missing file with a hash is not replaced and not cached`() {
        mockMvc.get("/_app/immutable/old.AbC123.js").andExpect {
            status { isNotFound() }
            header { string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate") }
        }
    }
}

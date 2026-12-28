package er.codes.saltyvote

import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertFailsWith

class NoLiveRequestsTest {
    @Test
    fun `tests cannot resolve live websites`() {
        assertFailsWith<UnknownHostException> { InetAddress.getByName("example.com") }
    }
}

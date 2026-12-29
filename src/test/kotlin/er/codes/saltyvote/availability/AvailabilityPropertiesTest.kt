package er.codes.saltyvote.availability

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.support.ResourcePropertySource
import kotlin.test.Test
import kotlin.test.assertEquals

/** The settings as they arrive from the files and the environment of the container */
class AvailabilityPropertiesTest {
    private val variable = "AVAILABILITY_AIRBNB_PRICE_OPERATION_ID"
    private val default = AvailabilityProperties().airbnb.priceOperationId

    private fun priceOperationId(
        file: String,
        vararg variables: Pair<String, String>,
    ): String {
        val environment = StandardEnvironment()
        // Only the given variables, not those of the machine running the test
        environment.propertySources.forEach { environment.propertySources.remove(it.name) }
        environment.propertySources.addLast(MapPropertySource("variables", variables.toMap()))
        environment.propertySources.addLast(ResourcePropertySource("classpath:$file"))
        return Binder
            .get(environment)
            .bind("availability", AvailabilityProperties::class.java)
            .get()
            .airbnb.priceOperationId
    }

    @Test
    fun `the price operation id has the same default everywhere`() {
        assertEquals(default, priceOperationId("application.properties"))
        assertEquals(default, priceOperationId("application-prod.properties"))
    }

    @Test
    fun `the price operation id can be replaced in production`() {
        assertEquals("op2", priceOperationId("application-prod.properties", variable to "op2"))
    }

    @Test
    fun `an empty price operation id arrives as empty, not as the default`() {
        assertEquals("", priceOperationId("application-prod.properties", variable to ""))
    }
}

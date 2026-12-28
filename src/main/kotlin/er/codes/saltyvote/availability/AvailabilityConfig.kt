package er.codes.saltyvote.availability

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import kotlin.random.Random

@Configuration
class AvailabilityConfig {
    /** Source of the irregular check times; tests pass a predictable one instead */
    @Bean
    fun availabilityRandom(): Random = Random.Default
}

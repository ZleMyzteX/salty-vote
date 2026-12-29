package er.codes.saltyvote.availability

import er.codes.saltyvote.TestcontainersConfiguration
import org.junit.jupiter.api.Nested
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.scheduling.annotation.Scheduled
import java.util.concurrent.TimeUnit
import kotlin.reflect.full.findAnnotation
import kotlin.test.Test
import kotlin.test.assertEquals

class AvailabilitySchedulerTest {
    @Nested
    @SpringBootTest
    @Import(TestcontainersConfiguration::class)
    inner class SwitchedOn {
        @Autowired lateinit var context: ApplicationContext

        @Test
        fun `the job is scheduled by default`() {
            assertEquals(1, context.getBeanNamesForType(AvailabilityScheduler::class.java).size)
        }
    }

    @Nested
    @SpringBootTest(properties = ["availability.enabled=false"])
    @Import(TestcontainersConfiguration::class)
    inner class SwitchedOff {
        @Autowired lateinit var context: ApplicationContext

        @Test
        fun `the application starts without the job`() {
            assertEquals(0, context.getBeanNamesForType(AvailabilityScheduler::class.java).size)
        }
    }

    @Test
    fun `the job runs every minute, but not right after the start`() {
        val schedule = AvailabilityScheduler::checkNext.findAnnotation<Scheduled>()!!

        assertEquals(5, schedule.initialDelay)
        assertEquals(1, schedule.fixedDelay)
        assertEquals(TimeUnit.MINUTES, schedule.timeUnit)
    }
}

package er.codes.saltyvote.location

import er.codes.saltyvote.TestcontainersConfiguration
import er.codes.saltyvote.auth.model.UserEntity
import er.codes.saltyvote.auth.repository.UserDao
import er.codes.saltyvote.jooq.enums.VoteType
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.jooq.tables.daos.VotesDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.location.geo.GeoPoint
import er.codes.saltyvote.location.geocoding.GeocodeResult
import er.codes.saltyvote.location.geocoding.Geocoder
import er.codes.saltyvote.location.routing.RouteResult
import er.codes.saltyvote.location.routing.RoutingProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import java.util.UUID

/**
 * Database-backed tests of the location feature. Geocoding and routing are stubbed: tests never call live services.
 */
@SpringBootTest(properties = ["travel.routing.provider=stub"])
@Import(TestcontainersConfiguration::class, LocationTestSupport.StubServices::class)
abstract class LocationTestSupport {
    @Autowired lateinit var userDao: UserDao

    @Autowired lateinit var votesDao: VotesDao

    @Autowired lateinit var voteOptionsDao: VoteOptionsDao

    fun user(): UserEntity = userDao.upsertFromAuthelia("user-${UUID.randomUUID().toString().take(8)}", "", false).user

    fun vote(creator: UserEntity): Votes =
        Votes(
            title = "Summer 2026",
            creatorId = creator.id,
            voteType = VoteType.RANKING,
            allowMulti = false,
            allowAnonymous = false,
            done = false,
            community = false,
        ).also(votesDao::insert)

    fun option(vote: Votes): VoteOptions =
        VoteOptions(voteId = vote.id, label = "Villa Floris", createdBy = vote.creatorId).also(voteOptionsDao::insert)

    @TestConfiguration(proxyBeanMethods = false)
    class StubServices {
        @Bean
        @Primary
        fun stubGeocoder(): Geocoder =
            object : Geocoder {
                override fun search(
                    query: String,
                    countryCode: String?,
                ) = if (query.equals("Medveja", ignoreCase = true)) listOf(MEDVEJA_CENTRE) else emptyList()
            }

        @Bean
        fun stubRoutingProvider(): RoutingProvider =
            object : RoutingProvider {
                override val name = "stub"

                override fun route(
                    from: GeoPoint,
                    to: GeoPoint,
                ) = RouteResult.Found(distanceMeters = 472_340, durationSeconds = 17_880)
            }
    }

    companion object {
        val MEDVEJA_CENTRE = GeocodeResult("Medveja, Lovran, Croatia", 45.2706, 14.2681, "Medveja", "HR")
    }
}

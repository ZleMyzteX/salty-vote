package er.codes.saltyvote.config

import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.PathResourceResolver
import java.util.concurrent.TimeUnit

@Configuration
class SpaWebConfig : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        // The names of these files contain a hash of their content, so a browser never has to ask for them again.
        // A missing file is a 404: the fallback below would be kept for a year in its place
        registry
            .addResourceHandler("/_app/immutable/**")
            .addResourceLocations("classpath:/static/_app/immutable/")
            .setCacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePrivate().immutable())
        registry
            .addResourceHandler("/**")
            .addResourceLocations("classpath:/static/")
            .resourceChain(true)
            .addResolver(
                object : PathResourceResolver() {
                    override fun getResource(
                        resourcePath: String,
                        location: Resource,
                    ): Resource? {
                        val requested = location.createRelative(resourcePath)
                        return if (requested.exists() && requested.isReadable) {
                            requested
                        } else {
                            ClassPathResource("/static/index.html")
                        }
                    }
                },
            )
    }
}

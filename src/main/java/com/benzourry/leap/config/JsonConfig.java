/*
* To change this license header, choose License Headers in Project Properties.
* To change this template file, choose Tools | Templates
* and open the template in the editor.
*/
package com.benzourry.leap.config;

import com.benzourry.leap.utility.jsonresponse.JsonResponseAwareJsonMessageConverter;
import com.benzourry.leap.utility.jsonresponse.JsonResponseSupportFactoryBean;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.hibernate7.Hibernate7Module;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.web.config.EnableSpringDataWebSupport;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 *
 * @author MohdRazif
 * based on the xml configuration by rkhairilzamrie
 * 
 */
@Configuration
@EnableSpringDataWebSupport(
        pageSerializationMode = EnableSpringDataWebSupport.PageSerializationMode.VIA_DTO
)
public class JsonConfig {

//    @Autowired
    @Bean
    public WebMvcConfigurer jsonMessageConverter(ObjectMapper objectMapper) {
        return new WebMvcConfigurer() {
            @Override
            public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
                objectMapper.configure(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES, true);
                objectMapper.enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                MappingJackson2HttpMessageConverter jsonConverter = new JsonResponseAwareJsonMessageConverter();
                jsonConverter.setObjectMapper(objectMapper);
                converters.add(0, jsonConverter);
            }
        };
    }

    /* For JSONMixin */
    @Bean
    public JsonResponseSupportFactoryBean jsonResponseSupportFactoryBean(){
        JsonResponseSupportFactoryBean jsonBean = new JsonResponseSupportFactoryBean();
        return jsonBean;
    }

    /**
     * Handles Hibernate lazy proxies (e.g. {@code Form$HibernateProxy}) so their
     * {@code hibernateLazyInitializer} (ByteBuddyInterceptor) is never serialized.
     * Without this, ObjectMapper#convertValue on any entity holding a lazy association
     * fails with "No serializer found for class ...ByteBuddyInterceptor".
     */
    @Bean
    public Module hibernateProxyModule() {
        return new Hibernate7Module()
                // Keep existing payloads: @Transient fields (e.g. App#providerNames, ...#cachedF)
                // are still serialized via their JSON getters.
                .configure(Hibernate7Module.Feature.USE_TRANSIENT_ANNOTATION, false)
                // Preserve the previous on-demand lazy loading during serialization.
                .configure(Hibernate7Module.Feature.FORCE_LAZY_LOADING, true)
                .configure(Hibernate7Module.Feature.WRITE_MISSING_ENTITIES_AS_NULL, true);
    }


//    @Bean
//    @Primary
//    public ObjectMapper objectMapper() {
//        return JsonMapper.builder()
//                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
//                .enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
//                .disable(SerializationFeature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)
//                .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
//                .enable(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES)
//                .build();
//    }


}
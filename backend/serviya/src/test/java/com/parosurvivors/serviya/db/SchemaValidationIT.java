package com.parosurvivors.serviya.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.TestPropertySource;

/**
 * Verificación M25: confirma que TODAS las entidades JPA pasan {@code ddl-auto: validate} contra un esquema
 * construido por la baseline de Flyway ({@code V1__baseline.sql}). Si una entidad no cuadra con el esquema,
 * Hibernate falla al construir el EntityManagerFactory y el contexto no carga → el test da error.
 *
 * <p>DESACTIVADO salvo {@code -Dschema.validate.it=true}. Necesita una MySQL con el esquema V1 ya aplicado
 * en la BD apuntada por {@code -Ddb.url} (+ {@code -Ddb.user}/{@code -Ddb.pass}). Flyway se desactiva aquí:
 * el esquema se provisiona fuera (V1 aplicado a un schema desechable) y este test solo valida entidades.</p>
 */
@EnabledIfSystemProperty(named = "schema.validate.it", matches = "true")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.datasource.url=${db.url}",
        "spring.datasource.username=${db.user}",
        "spring.datasource.password=${db.pass}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=false"
})
class SchemaValidationIT {

    @Test
    void allEntitiesValidateAgainstV1Schema() {
        // Si llegamos aquí, el contexto cargó con ddl-auto=validate → el esquema V1 satisface a todas
        // las entidades mapeadas. La aserción es implícita (arranque del contexto).
    }
}

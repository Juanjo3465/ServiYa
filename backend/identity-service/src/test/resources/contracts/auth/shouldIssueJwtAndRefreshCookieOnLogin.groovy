package contracts.auth

import org.springframework.cloud.contract.spec.Contract

/**
 * Contrato del borde del login (T6.19 / contrato 4.1–4.2, movido a identity-service en Fase 8A Slice 2).
 */
Contract.make {
    description("POST /auth/login devuelve el access token (JWT Bearer) en el cuerpo y fija el refresh en una cookie HttpOnly.")
    request {
        method 'POST'
        url '/api/v1/auth/login'
        headers {
            contentType(applicationJson())
        }
        body(
            email: 'user@example.com',
            password: 'Secret123!'
        )
    }
    response {
        status OK()
        headers {
            contentType(applicationJson())
            header('Set-Cookie', $(consumer('serviya_refresh=rt; Path=/api/v1/auth; HttpOnly; SameSite=Strict'),
                    producer(regex('serviya_refresh=.+'))))
        }
        body(
            token: $(consumer('eyJ.sample.jwt'),
                    producer(regex('[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+'))),
            tokenType: 'Bearer'
        )
    }
}

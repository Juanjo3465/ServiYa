package com.parosurvivors.serviya.users.infrastructure.mappers;

import com.parosurvivors.serviya.users.domain.EmailVerificationToken;
import com.parosurvivors.serviya.users.infrastructure.entities.EmailVerificationTokenEntity;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface EmailVerificationTokenPersistenceMapper {

    EmailVerificationToken toDomain(EmailVerificationTokenEntity entity);

    EmailVerificationTokenEntity toEntity(EmailVerificationToken domain);
}

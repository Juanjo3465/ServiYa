package com.parosurvivors.serviya.services.application.services;

import java.time.LocalTime;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.parosurvivors.serviya.services.application.dto.command.CreateServiceAvailabilityCommand;
import com.parosurvivors.serviya.services.application.dto.command.UpdateServiceAvailabilityCommand;
import com.parosurvivors.serviya.services.application.ports.input.ServiceAvailabilityServicePort;
import com.parosurvivors.serviya.services.application.ports.output.ServiceAvailabilityPersistencePort;
import com.parosurvivors.serviya.services.domain.ServiceAvailability;
import com.parosurvivors.serviya.shared.exceptions.BusinessRuleException;
import com.parosurvivors.serviya.shared.exceptions.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ServiceAvailabilityService implements ServiceAvailabilityServicePort {

    private final ServiceAvailabilityPersistencePort persistencePort;

    @Override
    public ServiceAvailability create(CreateServiceAvailabilityCommand command) {
        validate(command);
        ServiceAvailability availability = ServiceAvailability.builder()
                .serviceId(command.serviceId())
                .weekDay(command.weekDay())
                .startTime(command.startTime())
                .endTime(command.endTime())
                .isActive(command.isActive())
                .build();
        return persistencePort.save(availability);
    }

    @Override
    public void delete(Long id) {
        persistencePort.deleteById(id);
    }

    @Override
    public ServiceAvailability update(UpdateServiceAvailabilityCommand command) {
        ServiceAvailability existing = persistencePort.findById(command.id());

        validateForUpdate(command, existing);
        existing.setWeekDay(command.weekDay());
        existing.setStartTime(command.startTime());
        existing.setEndTime(command.endTime());
        existing.setActive(command.isActive());
        return persistencePort.update(existing);
    }

    @Override
    public List<ServiceAvailability> getByServiceId(long serviceId) {
        return persistencePort.findByServiceId(serviceId).stream()
                .filter(ServiceAvailability::isActive)
                .collect(Collectors.toList());
    }

    private void validate(CreateServiceAvailabilityCommand command) {
        if (command.serviceId() == null) {
            throw new BusinessRuleException("serviceId es requerido");
        }
        if (command.weekDay() < 0 || command.weekDay() > 6) {
            throw new BusinessRuleException("weekDay inválido");
        }
        if (command.startTime() == null || command.endTime() == null || !command.startTime().isBefore(command.endTime())) {
            throw new BusinessRuleException("Rango de horario inválido");
        }
    }

    private void validateForUpdate(UpdateServiceAvailabilityCommand command, ServiceAvailability existing) {
        if (existing == null) {
            throw new ResourceNotFoundException("Disponibilidad no encontrada");
        }
        if (command.weekDay() < 0 || command.weekDay() > 6) {
            throw new BusinessRuleException("weekDay inválido");
        }
        if (command.startTime() == null || command.endTime() == null || !command.startTime().isBefore(command.endTime())) {
            throw new BusinessRuleException("Rango de horario inválido");
        }
    }
}

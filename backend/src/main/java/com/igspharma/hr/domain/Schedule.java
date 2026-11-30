package com.igspharma.hr.domain;

import com.igspharma.common.persistence.TenantScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/** Horaire du planning : un salarié, un jour, un créneau, un poste (Officine, Gardiennage…), garde ou non. */
@Getter
@Setter
@Entity
@Table(name = "schedules")
public class Schedule extends TenantScoped {
    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID employeeId;
    @Column(nullable = false)
    private LocalDate date;
    @Column(nullable = false)
    private LocalTime startTime;
    @Column(nullable = false)
    private LocalTime endTime;
    @Column(nullable = false)
    private boolean guard;
    @Column(nullable = false)
    private String post = "Officine";
}

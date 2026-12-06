package com.igspharma.accounting.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@SuppressWarnings("unused")
public interface JournalEntryRepository extends JpaRepository<JournalEntry, UUID> {
    List<JournalEntry> findByCancelledFalseAndEntryDateBetweenOrderByEntryDateAscNumberAsc(LocalDate from, LocalDate to);
}

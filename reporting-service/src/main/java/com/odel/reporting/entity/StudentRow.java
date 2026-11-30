package com.odel.reporting.entity;

import java.time.Instant;
import java.util.UUID;

/** One row of reporting.student_snapshot: a student as the last refresh saw her. */
public record StudentRow(UUID studentId, UUID userId, String matricNumber, String fullName, UUID programmeId, String programmeCode, String programmeName,
                         Integer level, UUID centreId, String centreName, String status, boolean registered, int courseCount, int totalUnits,
                         boolean feePaid, Instant lastActiveAt, boolean activeWeek, boolean inactive, int daysInactive, Integer attendancePercent) {}

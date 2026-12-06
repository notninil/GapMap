package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface ClassRoomRepository extends JpaRepository<ClassRoom, Long> {
  @EntityGraph(attributePaths = "students")
  List<ClassRoom> findByTeacherId(Long id);

  List<ClassRoom> findByStudentsId(Long id);

  boolean existsByIdAndStudentsId(Long classRoomId, Long studentId);

  @Query("select c.id from ClassRoom c join c.students s where s.id = :studentId order by c.id")
  List<Long> enrolledIds(Long studentId);

  Optional<ClassRoom> findByJoinCode(String code);
}

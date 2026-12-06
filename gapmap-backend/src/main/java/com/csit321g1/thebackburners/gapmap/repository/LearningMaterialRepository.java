package com.csit321g1.thebackburners.gapmap.repository;

import java.util.*;
import org.springframework.data.jpa.repository.*;

import com.csit321g1.thebackburners.gapmap.entity.*;

public interface LearningMaterialRepository extends JpaRepository<LearningMaterial, Long> {
  List<LearningMaterial> findByTopicIdAndArchivedFalseOrderById(Long id);

  List<LearningMaterial> findByTopicIdInAndArchivedFalseOrderById(Collection<Long> ids);
}

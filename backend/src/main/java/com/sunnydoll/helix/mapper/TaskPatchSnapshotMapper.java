package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.TaskPatchSnapshot;
import org.apache.ibatis.annotations.Mapper;

/**
 * 任务每轮补丁与沙箱验证快照表 Mapper。
 */
@Mapper
public interface TaskPatchSnapshotMapper extends BaseMapper<TaskPatchSnapshot> {
}

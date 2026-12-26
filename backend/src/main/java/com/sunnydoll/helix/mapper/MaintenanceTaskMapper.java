package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * 维护任务主表 Mapper。
 */
@Mapper
public interface MaintenanceTaskMapper extends BaseMapper<MaintenanceTask> {
}

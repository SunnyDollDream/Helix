package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.TaskComment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 任务级协作评审留言表 Mapper。
 */
@Mapper
public interface TaskCommentMapper extends BaseMapper<TaskComment> {
}

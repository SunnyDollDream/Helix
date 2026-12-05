package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

public interface SysUserMapper extends BaseMapper<SysUser> {

    @Select("""
            SELECT COALESCE(SUM(total_tokens), 0)
            FROM maintenance_task
            WHERE created_by = #{userId}
              AND status IN ('COMPLETED', 'NEED_HUMAN_REVIEW', 'FAILED', 'CANCELLED')
              AND finished_at IS NOT NULL
              AND finished_at >= #{windowStart}
            """)
    long sumSettledTokensSince(@Param("userId") Long userId, @Param("windowStart") LocalDateTime windowStart);
}

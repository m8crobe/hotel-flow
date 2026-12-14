package com.hotelflow;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
interface HealthMapper {
    @Select("SELECT to_regnamespace('hotel') IS NOT NULL")
    boolean schemaExists();
}

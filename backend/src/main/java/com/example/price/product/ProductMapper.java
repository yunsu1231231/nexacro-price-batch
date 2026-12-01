package com.example.price.product;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

@Mapper
public interface ProductMapper {

    List<Product> search(@Param("productName") String productName,
                         @Param("category") String category,
                         @Param("limit") int limit);

    List<Product> findByIds(@Param("ids") Collection<String> ids);

    int updatePrice(@Param("productId") String productId,
                    @Param("price") long price,
                    @Param("version") int version);

    int insertSaveRequest(@Param("requestId") String requestId,
                          @Param("strategy") String strategy,
                          @Param("updatedRows") int updatedRows,
                          @Param("payloadHash") String payloadHash);

    SaveRequestRecord findSaveRequest(@Param("requestId") String requestId);

    SaveRequestRecord findSaveRequestLocked(@Param("requestId") String requestId);
}

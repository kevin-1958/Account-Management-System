package com.tanbo.account.model;

import java.util.ArrayList;
import java.util.List;

/** 分页结果（accounts / logs 通用） */
public class Page<T> {
    public List<T> list = new ArrayList<>();
    public int total;
    public int page = 1;
    public int pageSize = 50;

    public boolean hasMore(int loaded) {
        return loaded < total;
    }
}

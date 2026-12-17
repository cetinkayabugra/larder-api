package com.larder.web;

import java.util.UUID;

/** Who is making this request. Everything the API returns is limited to this customer. */
public interface CurrentCustomer {
    UUID id();
}

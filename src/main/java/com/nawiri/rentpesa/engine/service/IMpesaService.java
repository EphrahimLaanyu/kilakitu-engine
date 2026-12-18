package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.dto.mpesa.C2BCallback;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressCallback;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressRequest;

/**
 * @author joeabala
 *
 * Mpesa Service
 */
public interface IMpesaService {
    void express(ExpressRequest express);
    void expressCallback(ExpressCallback expressCallback);
    void c2bRegister();
    void c2bCallback(C2BCallback c2BCallback);

    /** Saves a paybill payment for staff to match by hand, without crediting any order. */
    void c2bRecordOnly(C2BCallback c2BCallback);

    /*void b2c(B2CRequest b2CRequest);
    void b2cCallback(B2CCallback b2CCallback);
    void c2bRegister();
    void mpesaQuery(int rentid, String checkoutRequestId);*/
}

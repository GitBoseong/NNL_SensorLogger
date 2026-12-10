package com.example.nll_sensortotext.storage

import android.content.Context

private const val CELLULAR_HEADER =
    "timestamp,latitude,longitude,altitude,gps_timestamp,RAT,isServingCell,MCC,MNC,OperatorName," +
    "CellIdentity,TrackingAreaCode,PhysicalCellId,ARFCN,SignalStrengthDbm,SignalStrengthAsu,SignalStrengthLevel," +
    "LTE_RSRP,LTE_RSRQ,LTE_RSSI,LTE_SINR,LTE_CQI,TimingAdvance,NR_SSB_RSRP,NR_SSB_RSRQ,NR_SSB_SINR," +
    "NR_CSI_RSRP,NR_CSI_RSRQ,NR_CSI_SINR"

internal fun cellularCsvWriter(context: Context, name: String, onFinished: (Result<String>) -> Unit) =
    CsvWriter<String>(context, name, CELLULAR_HEADER, formatRow = { it }, onFinished = onFinished)

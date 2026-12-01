package com.cyclestudio.app.sensor;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * Unpacks the BikeData Parcel sent by Peloton's com.onepeloton.affernetservice (IV1Interface).
 * Core metrics (RPM, centiwatts Power, CurrentResistance) appear at the very start of the Parcel.
 * Extended fields are read defensively so minor firmware schema additions never drop core telemetry.
 */
public class BikeData implements Parcelable {
    public static final Creator<BikeData> CREATOR = new Creator<BikeData>() {
        @Override
        public BikeData createFromParcel(Parcel parcel) {
            return new BikeData(parcel);
        }

        @Override
        public BikeData[] newArray(int size) {
            return new BikeData[size];
        }
    };

    public long rpm;
    public long powerCentiWatts;
    public long stepperMotorPosition;
    public long loadCellReading;
    public int currentResistance;
    public int targetResistance;
    public String fwVersion = "";
    public float v1Resistance = Float.NaN;
    public int adValue = 0;
    public String parseWarning = null;

    private BikeData(Parcel parcel) {
        readFromParcel(parcel);
    }

    private void readFromParcel(Parcel parcel) {
        this.rpm = parcel.readLong();
        this.powerCentiWatts = parcel.readLong();
        this.stepperMotorPosition = parcel.readLong();
        this.loadCellReading = parcel.readLong();
        this.currentResistance = parcel.readInt();
        this.targetResistance = parcel.readInt();

        try {
            this.fwVersion = parcel.readString();
            parcel.createByteArray(); // mPacketData
            parcel.readString(); // mPacketTime
            parcel.readInt(); // mStepperMotorStartPosition
            parcel.readInt(); // mStepperMotorEndPosition
            parcel.readInt(); // mCalibrationState
            parcel.readInt(); // mEncoderAngle
            parcel.readInt(); // mSystemState
            parcel.readInt(); // mErrorIndex
            parcel.readInt(); // mError1Code
            parcel.readString(); // mError1Time
            parcel.readInt(); // mError2Code
            parcel.readString(); // mError2Time
            parcel.readInt(); // mError3Code
            parcel.readString(); // mError3Time
            parcel.readInt(); // mError4Code
            parcel.readString(); // mError4Time
            parcel.readInt(); // mError5Code
            parcel.readString(); // mError5Time
            parcel.createIntArray(); // mErrorMap (safe variable-length read)
            parcel.readString(); // mLoadCellTable
            parcel.readInt(); // mLoadCellTableCrc
            parcel.readString(); // mPSerial
            parcel.readString(); // mQSerial
            parcel.readString(); // mBikeFrameSerial
            parcel.readString(); // mLoadCellSerial
            parcel.readFloat(); // mLoadCellOffset
            parcel.readInt(); // mDataWriteCycle
            parcel.readString(); // mDataWriteDate
            parcel.readString(); // mDataWriteTime
            parcel.readInt(); // mLoadCellZeroData
            parcel.readInt(); // mLoadCellCalSpan
            parcel.readInt(); // mLoadCellTempCount
            parcel.readFloat(); // mResistanceOffset
            parcel.readInt(); // mPositionOffset
            parcel.readInt(); // mLoadCellTableStatus
            this.v1Resistance = parcel.readFloat();
            parcel.readString(); // mLoadCellVersion
            parcel.readInt(); // mAppliedPositionOffset
            parcel.readInt(); // mStallThreshold
            parcel.readString(); // mHardwareVersion
            this.adValue = parcel.readInt();
        } catch (Throwable t) {
            this.parseWarning = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public float getWatts() {
        return powerCentiWatts / 100.0f;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeLong(rpm);
        dest.writeLong(powerCentiWatts);
        dest.writeLong(stepperMotorPosition);
        dest.writeLong(loadCellReading);
        dest.writeInt(currentResistance);
        dest.writeInt(targetResistance);
    }
}

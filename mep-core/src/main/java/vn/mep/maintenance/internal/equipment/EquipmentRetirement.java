package vn.mep.maintenance.internal.equipment;

import java.util.UUID;

/** Việc làm cùng transaction khi thiết bị ngừng dùng; gói kế hoạch cài để ngừng kế hoạch của thiết bị, tránh phụ thuộc ngược. */
public interface EquipmentRetirement {

    void retired(UUID equipmentId);
}

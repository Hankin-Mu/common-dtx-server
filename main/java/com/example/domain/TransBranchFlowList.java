package com.example.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 
 * @TableName s3c_trans_branch_flow_list
 */
@TableName(value ="s3c_trans_branch_flow_list")
@Data
public class TransBranchFlowList implements Serializable {
    /**
     * 
     */
    @TableId
    private Integer id;

    /**
     * 参与者服务接口名称
     */
    @TableField("interface_name")
    private String interfaceName;

    /**
     * 调用方法名
     */
    @TableField("method_name")
    private String methodName;

    /**
     * 
     */
    @TableField("business_key")
    private String businessKey;

    /**
     * 调用顺序号
     */
    @TableField("seq_num")
    private Integer seqNum;

    /**
     * 
     */
    @TableField("input_param")
    private Object inputParam;

    /**
     * 
     */
    @TableField("output_param")
    private Object outputParam;

    /**
     * FORWARD/REVERSE
     */
    @TableField("type")
    private String type;

    /**
     * SU/FA
     */
    @TableField("status")
    private String status;

    /**
     * 
     */
    @TableField("start_time")
    private Date startTime;

    /**
     * 
     */
    @TableField("end_time")
    private Date endTime;

    @TableField(exist = false)
    private static final long serialVersionUID = 1L;

    @Override
    public boolean equals(Object that) {
        if (this == that) {
            return true;
        }
        if (that == null) {
            return false;
        }
        if (getClass() != that.getClass()) {
            return false;
        }
        TransBranchFlowList other = (TransBranchFlowList) that;
        return (this.getId() == null ? other.getId() == null : this.getId().equals(other.getId()))
            && (this.getInterfaceName() == null ? other.getInterfaceName() == null : this.getInterfaceName().equals(other.getInterfaceName()))
            && (this.getMethodName() == null ? other.getMethodName() == null : this.getMethodName().equals(other.getMethodName()))
            && (this.getBusinessKey() == null ? other.getBusinessKey() == null : this.getBusinessKey().equals(other.getBusinessKey()))
            && (this.getSeqNum() == null ? other.getSeqNum() == null : this.getSeqNum().equals(other.getSeqNum()))
            && (this.getInputParam() == null ? other.getInputParam() == null : this.getInputParam().equals(other.getInputParam()))
            && (this.getOutputParam() == null ? other.getOutputParam() == null : this.getOutputParam().equals(other.getOutputParam()))
            && (this.getType() == null ? other.getType() == null : this.getType().equals(other.getType()))
            && (this.getStatus() == null ? other.getStatus() == null : this.getStatus().equals(other.getStatus()))
            && (this.getStartTime() == null ? other.getStartTime() == null : this.getStartTime().equals(other.getStartTime()))
            && (this.getEndTime() == null ? other.getEndTime() == null : this.getEndTime().equals(other.getEndTime()));
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((getId() == null) ? 0 : getId().hashCode());
        result = prime * result + ((getInterfaceName() == null) ? 0 : getInterfaceName().hashCode());
        result = prime * result + ((getMethodName() == null) ? 0 : getMethodName().hashCode());
        result = prime * result + ((getBusinessKey() == null) ? 0 : getBusinessKey().hashCode());
        result = prime * result + ((getSeqNum() == null) ? 0 : getSeqNum().hashCode());
        result = prime * result + ((getInputParam() == null) ? 0 : getInputParam().hashCode());
        result = prime * result + ((getOutputParam() == null) ? 0 : getOutputParam().hashCode());
        result = prime * result + ((getType() == null) ? 0 : getType().hashCode());
        result = prime * result + ((getStatus() == null) ? 0 : getStatus().hashCode());
        result = prime * result + ((getStartTime() == null) ? 0 : getStartTime().hashCode());
        result = prime * result + ((getEndTime() == null) ? 0 : getEndTime().hashCode());
        return result;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(getClass().getSimpleName());
        sb.append(" [");
        sb.append("Hash = ").append(hashCode());
        sb.append(", id=").append(id);
        sb.append(", interfaceName=").append(interfaceName);
        sb.append(", methodName=").append(methodName);
        sb.append(", businessKey=").append(businessKey);
        sb.append(", seqNum=").append(seqNum);
        sb.append(", inputParam=").append(inputParam);
        sb.append(", outputParam=").append(outputParam);
        sb.append(", type=").append(type);
        sb.append(", status=").append(status);
        sb.append(", startTime=").append(startTime);
        sb.append(", endTime=").append(endTime);
        sb.append(", serialVersionUID=").append(serialVersionUID);
        sb.append("]");
        return sb.toString();
    }
}
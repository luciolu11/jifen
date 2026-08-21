package com.lys.points.trade;

import com.lys.points.account.AccountService;
import com.lys.points.account.PointTransaction;
import com.lys.points.account.TransactionType;
import com.lys.points.common.exception.BusinessException;
import com.lys.points.trade.dto.TransferRequest;
import com.lys.points.trade.dto.TransferResult;
import com.lys.points.user.User;
import com.lys.points.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TransferService {

    private final UserRepository userRepository;
    private final AccountService accountService;

    /**
     * 用户间积分转账。为避免死锁，始终按 userId 升序加锁。
     * 借助 AccountService.applyDelta 的悲观锁 + 事务保证原子性与一致性。
     */
    @Transactional
    public TransferResult transfer(Long fromUserId, TransferRequest request) {
        User from = userRepository.findById(fromUserId)
                .orElseThrow(() -> BusinessException.notFound("付款账户不存在"));
        User to = userRepository.findByUsername(request.toUsername())
                .orElseThrow(() -> BusinessException.notFound("收款人不存在: " + request.toUsername()));

        if (to.getId().equals(fromUserId)) {
            throw new BusinessException("不能给自己转账");
        }
        if (!to.isEnabled()) {
            throw new BusinessException("收款人账号不可用");
        }

        long amount = request.amount();
        String note = request.note() == null ? "" : request.note();

        // 按 userId 升序加锁，防止并发转账互相死锁
        Long first = Math.min(fromUserId, to.getId());
        Long second = Math.max(fromUserId, to.getId());
        lock(first);
        lock(second);

        PointTransaction outTx = accountService.applyDelta(
                fromUserId, -amount, TransactionType.TRANSFER_OUT,
                "转账给 " + to.getUsername() + (note.isBlank() ? "" : "（" + note + "）"),
                "TRANSFER", null, to.getId());

        accountService.applyDelta(
                to.getId(), amount, TransactionType.TRANSFER_IN,
                "来自 " + from.getUsername() + " 的转账" + (note.isBlank() ? "" : "（" + note + "）"),
                "TRANSFER", null, fromUserId);

        return new TransferResult(from.getUsername(), to.getUsername(), amount, outTx.getBalanceAfter());
    }

    private void lock(Long userId) {
        accountService.getAccountForUpdate(userId);
    }
}

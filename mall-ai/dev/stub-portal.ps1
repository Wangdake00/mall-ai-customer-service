# T3 联调用 mall-portal 桩服务：只实现 4 个只读接口，返回固定数据
# 运行：powershell -ExecutionPolicy Bypass -File stub-portal.ps1
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$log = Join-Path $root "stub-requests.log"
$listener = New-Object System.Net.HttpListener
$listener.Prefixes.Add("http://127.0.0.1:18085/")
$listener.Start()
Write-Host "stub listening on http://127.0.0.1:18085"

$orderList = '{"code":200,"message":"操作成功","data":{"pageNum":1,"pageSize":5,"totalPage":1,"total":1,"list":[{"id":1001,"memberId":10001,"orderSn":"SN20261207001","status":2,"totalAmount":199.00,"payAmount":189.00,"createTime":"2026-12-01T10:30:00","paymentTime":"2026-12-01T10:35:00","deliveryTime":"2026-12-03T09:00:00","deliveryCompany":"顺丰速运","deliverySn":"SF1234567890","orderItemList":[{"productId":1,"productName":"小米蓝牙耳机 Air2","productQuantity":1,"productPrice":199.00}]}]}}'

$orderDetail = '{"code":200,"message":"操作成功","data":{"id":1001,"memberId":10001,"orderSn":"SN20261207001","status":2,"totalAmount":199.00,"payAmount":189.00,"createTime":"2026-12-01T10:30:00","paymentTime":"2026-12-01T10:35:00","deliveryTime":"2026-12-03T09:00:00","deliveryCompany":"顺丰速运","deliverySn":"SF1234567890","receiverName":"张三丰","receiverPhone":"13812345678","receiverCity":"广东省深圳市","receiverRegion":"南山区","receiverDetailAddress":"科技园路 1 号","orderItemList":[{"productId":1,"productName":"小米蓝牙耳机 Air2","productQuantity":1,"productPrice":199.00}]}}'

$productSearch = '{"code":200,"message":"操作成功","data":{"pageNum":1,"pageSize":5,"totalPage":1,"total":2,"list":[{"id":1,"name":"小米蓝牙耳机 Air2","price":199.00,"promotionPrice":169.00,"originalPrice":249.00,"subTitle":"主动降噪","stock":50,"sale":120,"publishStatus":1,"deleteStatus":0,"verifyStatus":1,"serviceIds":"1,3"},{"id":2,"name":"已下架的老款耳机","price":99.00,"stock":0,"publishStatus":0,"deleteStatus":0,"verifyStatus":1}]}}'

$productDetail = '{"code":200,"message":"操作成功","data":{"product":{"id":1,"name":"小米蓝牙耳机 Air2","price":199.00,"promotionPrice":169.00,"originalPrice":249.00,"subTitle":"主动降噪","pic":"https://img.example.com/1.jpg","stock":50,"sale":120,"publishStatus":1,"deleteStatus":0,"verifyStatus":1,"serviceIds":"1,3"},"couponList":[{"id":11,"name":"已过期满100减10","amount":10.00,"minPoint":100.00,"startTime":"2026-11-01T00:00:00","endTime":"2026-11-30T23:59:59"},{"id":12,"name":"可用的满50减5","amount":5.00,"minPoint":50.00,"startTime":"2026-11-01T00:00:00","endTime":"2027-12-31T23:59:59"}],"skuStockList":[]}}'

while ($listener.IsListening) {
    $ctx = $listener.GetContext()
    $req = $ctx.Request
    $res = $ctx.Response
    $path = $req.Url.AbsolutePath
    $auth = $req.Headers["Authorization"]
    Add-Content -Path $log -Value ("{0} {1} auth={2}" -f $req.HttpMethod, $req.RawUrl, $auth) -Encoding utf8

    $json = switch -Regex ($path) {
        '^/order/list$'         { $orderList }
        '^/order/detail/\d+$'   { $orderDetail }
        '^/product/search$'     { $productSearch }
        '^/product/detail/\d+$' { $productDetail }
        default                 { '{"code":404,"message":"stub: not found","data":null}' }
    }

    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $res.StatusCode = 200
    $res.ContentType = "application/json; charset=utf-8"
    $res.ContentLength64 = $bytes.Length
    $res.OutputStream.Write($bytes, 0, $bytes.Length)
    $res.Close()
}
